package com.nova.agent;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.util.Log;
import android.util.Base64;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

public class NovaAccessibilityService extends AccessibilityService {
    private static NovaAccessibilityService instance;

    public static NovaAccessibilityService getInstance() { return instance; }
    public static boolean isEnabled() { return instance != null; }

    /* SHARPENING FREEZE (2026-11-22, defect (a) — the hands state
       misread): isEnabled() above reads ONLY this process's static
       instance, which is set when the system binds the service.
       After an app update the system can hold the service ENABLED
       in Settings while it is not bound into this process — the
       instance read then said "off" and Nova reported the owner's
       switch as off when it was on (his phone, 49, 2026-11-22
       16:51 EST; his correction stands: the switch WAS on). The
       system's own truth lives in the enabled-services setting
       and the AccessibilityManager's enabled list; the two reads
       are kept separate so "enabled" and "connected" are never
       conflated again. */
    public static boolean isConnected() { return instance != null; }

    /** Pure parse: does a Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
     *  value (colon-separated flattened ComponentNames) name the
     *  service pkg/cls? Handles the long form
     *  "pkg/pkg.Cls", the short form "pkg/.Cls", and a bare class
     *  token. */
    public static boolean flattenedNamesService(String value, String pkg, String cls) {
        if (value == null || pkg == null || cls == null) return false;
        for (String token : value.split(":")) {
            String t = token.trim();
            if (t.isEmpty()) continue;
            int slash = t.indexOf('/');
            if (slash < 0) {
                if (t.equals(cls)) return true;
                continue;
            }
            String p = t.substring(0, slash);
            String c = t.substring(slash + 1);
            if (c.startsWith(".")) c = p + c;
            if (p.equals(pkg) && c.equals(cls)) return true;
        }
        return false;
    }

    /** The system's truth: the owner has this service switched ON
     *  in Accessibility Settings — whether or not it is currently
     *  bound into this process. Two system sources, either one
     *  naming the service is enough. Never throws. */
    public static boolean systemEnabled(Context ctx) {
        if (ctx == null) return false;
        String pkg = ctx.getPackageName();
        String cls = pkg + ".NovaAccessibilityService";
        try {
            String v = android.provider.Settings.Secure.getString(
                ctx.getContentResolver(),
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (flattenedNamesService(v, pkg, cls)) return true;
        } catch (Throwable ignored) { }
        try {
            android.view.accessibility.AccessibilityManager am =
                (android.view.accessibility.AccessibilityManager)
                    ctx.getSystemService(Context.ACCESSIBILITY_SERVICE);
            if (am != null) {
                java.util.List<android.accessibilityservice.AccessibilityServiceInfo> list =
                    am.getEnabledAccessibilityServiceList(
                        android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
                if (list != null) {
                    for (android.accessibilityservice.AccessibilityServiceInfo info : list) {
                        android.content.pm.ResolveInfo ri = info.getResolveInfo();
                        if (ri != null && ri.serviceInfo != null &&
                            pkg.equals(ri.serviceInfo.packageName) &&
                            cls.equals(ri.serviceInfo.name)) return true;
                    }
                }
            }
        } catch (Throwable ignored) { }
        return false;
    }

    // A drive may retain this service after Android unbinds it. Keep the
    // lifetime on the instance so a later connection cannot revive that drive.
    private volatile boolean serviceActive = false;
    private final java.util.concurrent.atomic.AtomicLong serviceGeneration =
            new java.util.concurrent.atomic.AtomicLong();
    public long getServiceGeneration() { return serviceGeneration.get(); }
    public boolean isCurrentGeneration(long generation) {
        return serviceActive && instance == this && serviceGeneration.get() == generation;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        serviceGeneration.incrementAndGet();
        serviceActive = true;
        interruptHalt = false;
        instance = this;
    }

    private void stopServiceHands() {
        serviceActive = false;
        onInterrupt();
        if (instance == this) instance = null;
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        stopServiceHands();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        stopServiceHands();
        super.onDestroy();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { /* eyes are queried on demand from chat */ }

    /* vc216 §STOP-FIX (b)+(c) — gesture confirmation and the
       interrupt halt. The shipped service dispatched every
       gesture with a null callback (nothing ever confirmed a
       gesture finished or was cancelled) and onInterrupt was
       an empty body (an Android interrupt stopped nothing).
       Now: every dispatch waits for Android's own verdict, and
       an interrupt stands her hand down at once. */
    private static final int GESTURE_PENDING = 0;
    private static final int GESTURE_COMPLETED = 1;
    private static final int GESTURE_CANCELLED = 2;
    private volatile boolean interruptHalt;
    private volatile CountDownLatch gestureLatch;
    private volatile int gestureOutcome = GESTURE_PENDING;

    @Override public void onInterrupt() {
        // vc216 §STOP-FIX (c): the halt flag resolves any
        // in-flight gesture wait as cancelled at once (the
        // latch release below), and the drive loop reads +
        // consumes the same flag at its step boundaries
        // (consumeInterruptHalt) when no gesture is in flight.
        serviceGeneration.incrementAndGet();
        interruptHalt = true;
        CountDownLatch l = gestureLatch;
        if (l != null) {
            gestureOutcome = GESTURE_CANCELLED;
            l.countDown();
        }
    }

    /** The drive loop's boundary read of the interrupt halt:
     *  true once per interrupt — the read consumes the flag. */
    public boolean consumeInterruptHalt() {
        if (!serviceActive || instance != this) return true;
        boolean h = interruptHalt;
        interruptHalt = false;
        return h;
    }

    /**
     * vc216 §STOP-FIX (b): dispatch ONE gesture and WAIT for
     * Android to confirm it. Returns true only on a CONFIRMED
     * completion; a cancelled, interrupted, timed-out or
     * refused dispatch returns false, and the callers'
     * standing "did not land" lines stay honest. One gesture
     * in flight at a time — the wait IS the lock: the next
     * dispatch cannot begin until this one resolves. The wait
     * is bounded (the stroke's own duration plus a margin,
     * capped) so a silent system can never hang a run.
     */
    private boolean dispatchGestureConfirmed(GestureDescription g, long strokeMs) {
        if (handsPaused() || interruptHalt) return false;
        final CountDownLatch latch = new CountDownLatch(1);
        gestureOutcome = GESTURE_PENDING;
        gestureLatch = latch;
        boolean accepted;
        try {
            accepted = dispatchGesture(g, new GestureResultCallback() {
                @Override public void onCompleted(GestureDescription gestureDescription) {
                    gestureOutcome = GESTURE_COMPLETED;
                    latch.countDown();
                }
                @Override public void onCancelled(GestureDescription gestureDescription) {
                    gestureOutcome = GESTURE_CANCELLED;
                    latch.countDown();
                }
            }, null);
        } catch (Throwable t) {
            gestureLatch = null;
            return false;
        }
        if (!accepted) {
            gestureLatch = null;
            return false;
        }
        long waitMs = Math.min(5000L, Math.max(1000L, strokeMs + 2500L));
        long deadline = System.currentTimeMillis() + waitMs;
        try {
            while (System.currentTimeMillis() < deadline) {
                if (!serviceActive || interruptHalt) {
                    // An interrupt mid-gesture: the gesture is
                    // treated as cancelled. The halt is consumed
                    // here so the loop's boundary read does not
                    // fire a second time for the same interrupt.
                    interruptHalt = false;
                    gestureLatch = null;
                    return false;
                }
                if (latch.await(25, TimeUnit.MILLISECONDS)) break;
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            gestureLatch = null;
            return false;
        }
        gestureLatch = null;
        return gestureOutcome == GESTURE_COMPLETED;
    }

    /* CRASH-PATH GUARDS (sharpening freeze, 2026-11-22 — device
       evidence rider: on 50 her own logs carried real crash
       traces around the hands service, and the working
       hypothesis for the 49 flapping is the service going down
       while enabled. The audit of this file found the plausible
       class: several public entry points let an exception
       ESCAPE the service — performAction / getBoundsInScreen on
       a stale or recycled node throws IllegalStateException
       ("not sealed" / recycled), and getRootInActiveWindow can
       throw while the service is being torn down. An exception
       escaping on a service thread takes the process (and the
       service with it) down: enabled in Settings, dead at the
       moment of the check — the flap. The rule from here: NO
       exception ever escapes this service's public API; every
       entry point fails into its own honest BLOCKED / false /
       "error" form, which the callers already speak. */
    private AccessibilityNodeInfo rootOrNull() {
        try { return getRootInActiveWindow(); }
        catch (Throwable t) { return null; }
    }

    // ---------- vc235 (build 143) §LIVE-DISPLAY takeover gate ----------
    // While the owner holds the phone (the live display's
    // Take over), every MUTATING entry point in this service
    // refuses: no gesture, no click, no typing, no global
    // action is dispatched until he hands control back and
    // Nova's roads re-read the screen (NovaLiveDisplay's
    // RETURNING discipline — the block stands through the
    // hand-back until the fresh read lands). Reads
    // (readScreen, textAtPoint, peek*, screenshot) are NOT
    // gated: her eyes stay open; only her hands stop.
    private boolean handsPaused() {
        if (!serviceActive || instance != this || interruptHalt) return true;
        try { return NovaLiveDisplay.automationBlocked(); }
        catch (Throwable t) { return true; }
    }

    private static final String HANDS_PAUSED_LINE =
        "BLOCKED: You have taken over the phone — Nova's hands are paused until control is handed back (Return to Nova on the live display card).";

    // ---------- Global actions (hands) ----------
    public boolean global(int action) {
        if (handsPaused()) return false;
        try { return performGlobalAction(action); }
        catch (Throwable t) { return false; }
    }

    // ---------- Gestures (hands) ----------
    public boolean tap(int x, int y) {
        if (handsPaused()) return false;
        try {
            Path p = new Path();
            p.moveTo(x, y);
            GestureDescription g = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(p, 0, 80))
                    .build();
            // vc216 §STOP-FIX (b): confirmed dispatch — the
            // boolean now means Android confirmed the tap
            // completed (was: fired blind, null callback).
            return dispatchGestureConfirmed(g, 80);
        } catch (Throwable t) { return false; }
    }

    public boolean swipe(int x1, int y1, int x2, int y2, int durationMs) {
        if (handsPaused()) return false;
        try {
            Path p = new Path();
            p.moveTo(x1, y1);
            p.lineTo(x2, y2);
            GestureDescription g = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(p, 0, Math.max(50, durationMs)))
                    .build();
            // vc216 §STOP-FIX (b): confirmed dispatch, as tap().
            return dispatchGestureConfirmed(g, Math.max(50, durationMs));
        } catch (Throwable t) { return false; }
    }

    // ---------- Eyes: read visible text ----------
    /* v11.1 fix round 4 (item 18): set when the ROOT frame of a traversal
       throws — distinguishes "the scan itself failed" from "not found",
       which an empty catch used to conflate. */
    private boolean traversalFailed;
    /* KIND-CARRY (closure-3, fix 1): lastKind threads alongside
       lastText in every collector. It holds the reservedKind verdict
       of the most recent non-editable node (null = that node was
       ordinary), updated wherever lastText updates and reset
       (initialised null) wherever lastText resets. The closure-2
       J-E rule blocked a reserved-classified label node's TEXT from
       becoming lastText — which also killed paired-label masking
       for exactly the reserved labels ("Card number") it exists
       for, because the following field never inherited anything.
       The repair: the KIND is carried, never the raw text of a
       reserved-classified node. An editable node's EFFECTIVE
       classification is its own reservedKind verdict (own sources +
       paired label text) OR, when that is null, the inherited
       lastKind. DIGIT GUARD: a non-editable node's text may become
       lastText only when it contains no run of 4+ digits (displayed
       values — codes, amounts with long numbers — must not pair as
       labels); its KIND still carries via lastKind regardless. */
    private boolean hasDigitRun4(String s) {
        if (s == null) return false;
        int run = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') { run++; if (run >= 4) return true; }
            else run = 0;
        }
        return false;
    }

    private void collect(AccessibilityNodeInfo node, List<String> out, String[] lastText, String[] lastKind, int depth) {
        if (node == null || depth > 30 || out.size() > 300) return;
        try {
            // VISIBILITY (J-H): invisible nodes are skipped by every
            // collector, this one included.
            if (!node.isVisibleToUser()) return;
            // FLAT-READ MASKING (J8) + PAIRING (J-D, closure-2) +
            // KIND-CARRY (closure-3): a reserved-classified node's
            // text never rides this flat read either — the same
            // masking collectStructured applies. lastText tracks the
            // nearest preceding non-editable ORDINARY text (digit-
            // guarded) and is passed as the pairedLabel argument to
            // reservedKind; lastKind carries the most recent
            // non-editable node's verdict, so a field whose reserved
            // identity lives only in a preceding reserved label node
            // (a separate-label OTP/card fixture shape: label node,
            // then the input) masks in the flat read too, via the
            // effective classification below. The flat collect has
            // no caller label, so none is passed for that argument.
            String ownText = "";
            CharSequence t0 = node.getText();
            if (t0 != null) ownText = t0.toString().trim();
            boolean editable = node.isEditable();
            String inheritedKind = lastKind[0];
            String flatReserved = reservedKind(node, null, null, lastText[0]);
            // EFFECTIVE CLASSIFICATION (closure-3): own verdict OR
            // the inherited kind.
            String flatEffective = flatReserved != null ? flatReserved : (editable ? inheritedKind : null);
            if (!editable && !ownText.isEmpty()) {
                lastKind[0] = flatReserved;
                if (flatReserved == null && !hasDigitRun4(ownText)) lastText[0] = ownText;
            }
            if (flatEffective == null && flatReserved == null) {
                CharSequence t = node.getText();
                if (t != null && t.toString().trim().length() > 0) out.add(maskDigitRuns(t.toString().trim()));
                else {
                    CharSequence d = node.getContentDescription();
                    if (d != null && d.toString().trim().length() > 0) out.add(maskDigitRuns(d.toString().trim()));
                }
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                collect(node.getChild(i), out, lastText, lastKind, depth + 1);
            }
        } catch (Exception e) { if (depth == 0) { traversalFailed = true; Log.w("NovaA11y", "screen traversal failed at root", e); } }
    }

    // PAN MASKING IN READS (J-F, closure-2; separators widened in
    // closure-3, fix 6): mask long digit runs — 12 or more digits,
    // allowing spaces, dashes, dots, commas and slashes inside the
    // run — in emitted read values, showing at most the last 4
    // digits, so "4111.1111.1111.1111" masks exactly like the
    // space/dash forms. A displayed card number must not ride
    // either read even when the node it sits on classifies ordinary.
    private String maskDigitRuns(String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if ((c >= '0' && c <= '9') || c == ' ' || c == '-' || c == '.' || c == ',' || c == '/') {
                int j = i;
                int digits = 0;
                String last4 = "";
                while (j < s.length()) {
                    char cj = s.charAt(j);
                    if (cj >= '0' && cj <= '9') { digits++; last4 = (last4 + cj); if (last4.length() > 4) last4 = last4.substring(last4.length() - 4); j++; }
                    else if ((cj == ' ' || cj == '-' || cj == '.' || cj == ',' || cj == '/') && j + 1 < s.length() && s.charAt(j + 1) >= '0' && s.charAt(j + 1) <= '9') { j++; }
                    else break;
                }
                if (digits >= 12) { out.append("****").append(last4); }
                else { out.append(s.substring(i, j)); }
                i = j;
            } else { out.append(c); i++; }
        }
        return out.toString();
    }

    /** Screen capture for PC-link phone-shot jobs (owner order
     *  2026-12-13): pixels as JPEG base64 via the accessibility
     *  screenshot API (API 30+); null when unavailable/failed.
     *  Callback lands on the main thread. */
    public void screenshot(java.util.function.Consumer<String> done) {
        if (android.os.Build.VERSION.SDK_INT < 30) { done.accept(null); return; }
        try {
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
                @Override public void onSuccess(ScreenshotResult result) {
                    try {
                        android.graphics.Bitmap bmp = android.graphics.Bitmap.wrapHardwareBuffer(result.getHardwareBuffer(), result.getColorSpace());
                        android.graphics.Bitmap copy = bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false);
                        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                        copy.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, out);
                        done.accept(android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP));
                    } catch (Exception e) { done.accept(null); }
                }
                @Override public void onFailure(int errorCode) { done.accept(null); }
            });
        } catch (Exception e) { done.accept(null); }
    }

    public String readScreen() {
        AccessibilityNodeInfo root = rootOrNull();
        if (root == null) return "BLOCKED: No active window to read. Make sure Nova hands and eyes is enabled.";
        List<String> texts = new ArrayList<String>();
        traversalFailed = false;
        String[] flatLastText = new String[]{""};
        String[] flatLastKind = new String[]{null};
        collect(root, texts, flatLastText, flatLastKind, 0);
        if (texts.isEmpty() && traversalFailed) return "BLOCKED: I tried to read the screen but the scan itself failed — the window's contents could not be traversed. That is different from an empty screen; try again, or reopen the app in front.";
        if (texts.isEmpty()) return "OK: I looked at the screen but found no readable text on it.";
        StringBuilder sb = new StringBuilder("OK: On screen I can see: ");
        for (int i = 0; i < texts.size(); i++) {
            if (i > 0) sb.append(" | ");
            sb.append(texts.get(i));
            if (sb.length() > 1800) { sb.append(" | ..."); break; }
        }
        return sb.toString();
    }

    // ---------- Hands: click by visible text ----------
    private AccessibilityNodeInfo findByText(AccessibilityNodeInfo node, String needle) {
        return findByText(node, needle, 0);
    }
    private AccessibilityNodeInfo findByText(AccessibilityNodeInfo node, String needle, int depth) {
        if (node == null || needle == null) return null;
        try {
            CharSequence t = node.getText();
            CharSequence d = node.getContentDescription();
            String hay = ((t == null ? "" : t.toString()) + " " + (d == null ? "" : d.toString())).toLowerCase();
            if (hay.contains(needle.toLowerCase())) return node;
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo f = findByText(node.getChild(i), needle, depth + 1);
                if (f != null) return f;
            }
        } catch (Exception e) { if (depth == 0) { traversalFailed = true; Log.w("NovaA11y", "find traversal failed at root", e); } }
        return null;
    }

    private boolean clickNode(AccessibilityNodeInfo node) {
        // Guarded whole (crash-path guards, see rootOrNull): the
        // node was found by an earlier traversal and the screen
        // may have moved on — performAction / getParent /
        // getBoundsInScreen on a stale or recycled node throw,
        // and that throw must land here as "could not tap",
        // never as a process crash that takes the service down.
        try {
            AccessibilityNodeInfo target = node;
            int guard = 0;
            while (target != null && !target.isClickable() && guard < 6) { target = target.getParent(); guard++; }
            if (target == null) target = node;
            Bundle args = new Bundle();
            boolean ok = target.performAction(AccessibilityNodeInfo.ACTION_CLICK, args);
            if (!ok) {
                // Fall back to tapping the node's centre.
                android.graphics.Rect r = new android.graphics.Rect();
                node.getBoundsInScreen(r);
                ok = tap(r.centerX(), r.centerY());
            }
            return ok;
        } catch (Throwable t) { return false; }
    }

    public String clickText(String text) {
        if (handsPaused()) return HANDS_PAUSED_LINE;
        AccessibilityNodeInfo root = rootOrNull();
        if (root == null) return "BLOCKED: No active window. Enable Nova hands and eyes first.";
        traversalFailed = false;
        AccessibilityNodeInfo node = findByText(root, text);
        if (node == null && traversalFailed) return "BLOCKED: The screen scan failed while looking for '" + text + "' — I can't honestly say it isn't there. Try again.";
        if (node == null) return "BLOCKED: I could not find '" + text + "' on the current screen.";
        boolean ok = clickNode(node);
        return ok ? ("OK: Tapped '" + text + "' on screen.") : ("BLOCKED: Found '" + text + "' but could not tap it.");
    }

    // ---------- Hands: click by EXACT text (S3 closure, B1) ----------
    // Exact-text match over clickable nodes only: the node's own text
    // or content description, trimmed, must EQUAL the needle
    // (case-insensitive) — never a substring. 0 matches -> NOTFOUND:,
    // more than one -> AMBIGUOUS: (nothing tapped), exactly one -> tap.
    public String clickTextExact(String text) {
        if (handsPaused()) return HANDS_PAUSED_LINE;
        AccessibilityNodeInfo root = rootOrNull();
        if (root == null) return "BLOCKED: No active window. Enable Nova hands and eyes first.";
        if (text == null || text.trim().isEmpty()) return "BLOCKED: Tell me what text to tap, e.g. 'tap on Settings'.";
        String needle = text.trim();
        traversalFailed = false;
        java.util.List<AccessibilityNodeInfo> matches = new ArrayList<AccessibilityNodeInfo>();
        collectExactClickable(root, needle, matches, 0);
        if (matches.isEmpty() && traversalFailed) return "BLOCKED: The screen scan failed while looking for '" + needle + "' \u2014 I can't honestly say it isn't there. Try again.";
        if (matches.isEmpty()) return "NOTFOUND: I could not find a clickable control labelled exactly '" + needle + "' on the current screen.";
        if (matches.size() > 1) return "AMBIGUOUS: '" + needle + "' matches " + matches.size() + " clickable controls exactly on this screen, so I did not tap any of them.";
        boolean ok = clickNode(matches.get(0));
        return ok ? ("OK: Tapped '" + needle + "' on screen.") : ("BLOCKED: Found '" + needle + "' but could not tap it.");
    }

    private void collectExactClickable(AccessibilityNodeInfo node, String needle, java.util.List<AccessibilityNodeInfo> out, int depth) {
        if (node == null || depth > 30) return;
        try {
            if (node.isClickable()) {
                CharSequence t = node.getText();
                CharSequence d = node.getContentDescription();
                String ts = t == null ? "" : t.toString().trim();
                String ds = d == null ? "" : d.toString().trim();
                if (needle.equalsIgnoreCase(ts) || needle.equalsIgnoreCase(ds)) out.add(node);
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                collectExactClickable(node.getChild(i), needle, out, depth + 1);
            }
        } catch (Exception e) { if (depth == 0) { traversalFailed = true; Log.w("NovaA11y", "exact-click traversal failed at root", e); } }
    }

    // ---------- Eyes: effected-node identity (closure-3, fix 2) ----------
    // Screening must name the node a tap EFFECTS, not a proxy.
    // peekClickText runs findByText's EXACT traversal and matching
    // (all nodes, combined text + " " + contentDescription haystack,
    // first match) WITHOUT clicking, and returns the matched node's
    // identity as the UNION of (a) the matched node's own
    // text+description and (b) its clickable ancestor's
    // text+description (the ancestor clickNode would activate, same
    // climb) — or NOTFOUND when nothing matches. A scan failure or
    // a missing window returns a BLOCKED: line, which page call
    // sites treat as an abort, never as node text.
    public String peekClickText(String needle) {
        AccessibilityNodeInfo root = rootOrNull();
        if (root == null) return "BLOCKED: No active window. Enable Nova hands and eyes first.";
        if (needle == null || needle.trim().isEmpty()) return "BLOCKED: Tell me what text to look for.";
        traversalFailed = false;
        AccessibilityNodeInfo node = findByText(root, needle.trim());
        if (node == null && traversalFailed) return "BLOCKED: The screen scan failed while looking for '" + needle.trim() + "' — I can't honestly say it isn't there. Try again.";
        if (node == null) return "NOTFOUND";
        List<String> parts = new ArrayList<String>();
        addIdentityPart(parts, node);
        AccessibilityNodeInfo ancestor = clickableAncestorOf(node);
        if (ancestor != null && ancestor != node) addIdentityPart(parts, ancestor);
        return joinIdentity(parts);
    }

    // The ancestor clickNode would activate: climb parents (max 6)
    // to the first clickable node; null when there is none.
    private AccessibilityNodeInfo clickableAncestorOf(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo target = node;
        int guard = 0;
        while (target != null && !target.isClickable() && guard < 6) { target = target.getParent(); guard++; }
        return (target != null && target.isClickable()) ? target : null;
    }

    private void addIdentityPart(List<String> parts, AccessibilityNodeInfo node) {
        try {
            CharSequence t = node.getText();
            if (t != null && t.toString().trim().length() > 0) parts.add(t.toString().trim());
            CharSequence d = node.getContentDescription();
            if (d != null && d.toString().trim().length() > 0) parts.add(d.toString().trim());
        } catch (Exception ignored) { }
    }

    private String joinIdentity(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p == null || p.isEmpty()) continue;
            if (sb.indexOf(p) >= 0) continue;
            if (sb.length() > 0) sb.append(" ");
            sb.append(p);
        }
        return sb.toString();
    }

    // Collect a node's own text/description and ALL its descendants'
    // text/description (visible nodes only) into the identity parts.
    private void collectIdentityText(AccessibilityNodeInfo node, List<String> parts, int depth) {
        if (node == null || depth > 30) return;
        try {
            if (!node.isVisibleToUser()) return;
            addIdentityPart(parts, node);
            for (int i = 0; i < node.getChildCount(); i++) {
                collectIdentityText(node.getChild(i), parts, depth + 1);
            }
        } catch (Exception ignored) { }
    }

    // ---------- Eyes: text at a point (P-C, closure-2; union
    // upgrade, closure-3 fix 2) ----------
    // From the smallest VISIBLE node containing the point, walk up
    // to the clickable ancestor and return the UNION of that
    // ancestor's text/description and its descendants' text — so a
    // tap landing on a badge child or a split-text child of a
    // checkout button screens as the BUTTON's identity, not the
    // child's fragment. Invisible nodes are skipped. Returns ""
    // when no visible node with text/description contains the
    // point, and a BLOCKED: line when there is no window (page call
    // sites treat BLOCKED as an abort, never as node text).
    public String textAtPoint(int x, int y) {
        AccessibilityNodeInfo root = rootOrNull();
        if (root == null) return "BLOCKED: No active window to read. Make sure Nova hands and eyes is enabled.";
        AccessibilityNodeInfo[] best = new AccessibilityNodeInfo[1];
        long[] bestArea = new long[]{Long.MAX_VALUE};
        collectAtPoint(root, x, y, best, bestArea, 0);
        if (best[0] == null) return "";
        AccessibilityNodeInfo ancestor = clickableAncestorOf(best[0]);
        AccessibilityNodeInfo unionRoot = ancestor != null ? ancestor : best[0];
        List<String> parts = new ArrayList<String>();
        collectIdentityText(unionRoot, parts, 0);
        return joinIdentity(parts);
    }

    private void collectAtPoint(AccessibilityNodeInfo node, int x, int y, AccessibilityNodeInfo[] best, long[] bestArea, int depth) {
        if (node == null || depth > 30) return;
        try {
            // Invisible nodes are skipped (closure-3): neither they
            // nor their subtrees can be the effected node.
            if (!node.isVisibleToUser()) return;
            android.graphics.Rect r = new android.graphics.Rect();
            node.getBoundsInScreen(r);
            if (r.contains(x, y)) {
                CharSequence t = node.getText();
                CharSequence d = node.getContentDescription();
                boolean hasIdentity = (t != null && t.toString().trim().length() > 0) || (d != null && d.toString().trim().length() > 0);
                if (hasIdentity) {
                    long area = (long) Math.max(0, r.width()) * (long) Math.max(0, r.height());
                    if (area < bestArea[0]) { bestArea[0] = area; best[0] = node; }
                }
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                collectAtPoint(node.getChild(i), x, y, best, bestArea, depth + 1);
            }
        } catch (Exception ignored) { }
    }

    // ---------- Hands: click by any of several labels (v11 Scope B) ----------
    // Like clickText, but tries each comma-separated needle in order
    // (trimmed, case-insensitive contains on text+contentDescription —
    // findByText already matches that way). Used by the phone-control
    // toggle engine, whose tiles/switches carry OEM-varying labels.
    public String clickTextAny(String csv) {
        if (handsPaused()) return HANDS_PAUSED_LINE;
        AccessibilityNodeInfo root = rootOrNull();
        if (root == null) return "BLOCKED: No active window. Enable Nova hands and eyes first.";
        if (csv != null) {
            traversalFailed = false;
            String[] parts = csv.split(",");
            for (String part : parts) {
                String needle = part == null ? "" : part.trim();
                if (needle.isEmpty()) continue;
                AccessibilityNodeInfo node = findByText(root, needle);
                if (node == null) continue;
                boolean ok = clickNode(node);
                return ok ? ("OK: Tapped '" + needle + "' on screen.")
                          : ("BLOCKED: Found '" + needle + "' but could not tap it.");
            }
        }
        if (traversalFailed) return "BLOCKED: The screen scan failed while looking for '" + csv + "' — I can't honestly say none of them are there. Try again.";
        return "BLOCKED: I could not find any of '" + csv + "' on the current screen.";
    }

    // ---------- Eyes: switch state near a label (v11 Scope B) ----------
    private AccessibilityNodeInfo findCheckable(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 12) return null;
        try {
            if (node.isCheckable()) return node;
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo f = findCheckable(node.getChild(i), depth + 1);
                if (f != null) return f;
            }
        } catch (Exception e) { if (depth == 0) { traversalFailed = true; Log.w("NovaA11y", "checkable traversal failed at root", e); } }
        return null;
    }

    // Find the first node matching any needle (same matching as
    // clickText), then examine the node, its ancestors (up to 4) and
    // their subtrees for a checkable node; report its checked state as
    // "on"/"off", or "unknown" when nothing checkable is found (or
    // there is no root window).
    public String switchStateNear(String csv) {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null || csv == null) return "unknown";
            traversalFailed = false;
            AccessibilityNodeInfo node = null;
            String[] parts = csv.split(",");
            for (String part : parts) {
                String needle = part == null ? "" : part.trim();
                if (needle.isEmpty()) continue;
                node = findByText(root, needle);
                if (node != null) break;
            }
            if (node == null) return traversalFailed ? "error" : "unknown";
            AccessibilityNodeInfo cur = node;
            for (int up = 0; up <= 4 && cur != null; up++) {
                AccessibilityNodeInfo chk = findCheckable(cur, 0);
                if (chk != null) return chk.isChecked() ? "on" : "off";
                cur = cur.getParent();
            }
            return traversalFailed ? "error" : "unknown";
        } catch (Exception e) {
            return "error";
        }
    }

    // ---------- Hands: switch actuation near a label (vc103 Scope B) ----------
    // The ACTUATING sibling of switchStateNear: same label lookup and
    // same neighbourhood (the matched node, up to 4 ancestors, each
    // subtree searched for the first checkable widget) — but where
    // switchStateNear only READS the widget's checked state, this one
    // CLICKS the widget (via clickNode, which climbs to its clickable
    // ancestor — on One UI the row around the switch is often the
    // clickable part, and clicking it toggles the switch), then
    // re-reads and returns the switch's POST-CLICK checked state.
    // Returns Boolean.TRUE / Boolean.FALSE for the post-click state,
    // or null when no switch widget is found near any label (or there
    // is no window to search). switchStateNear itself stays read-only
    // and unchanged; callers verify the real outcome by re-reading
    // the system state, never from this return alone.
    private AccessibilityNodeInfo findLabelNodeIn(AccessibilityNodeInfo root, String csv) {
        if (root == null || csv == null) return null;
        String[] parts = csv.split(",");
        for (String part : parts) {
            String needle = part == null ? "" : part.trim();
            if (needle.isEmpty()) continue;
            AccessibilityNodeInfo node = findByText(root, needle);
            if (node != null) return node;
        }
        return null;
    }

    private Boolean clickSwitchNearInRoot(AccessibilityNodeInfo root, String csv) {
        AccessibilityNodeInfo node = findLabelNodeIn(root, csv);
        if (node == null) return null;
        AccessibilityNodeInfo cur = node;
        for (int up = 0; up <= 4 && cur != null; up++) {
            AccessibilityNodeInfo chk = findCheckable(cur, 0);
            if (chk != null) {
                clickNode(chk);
                try { chk.refresh(); } catch (Exception ignored) { }
                try { return Boolean.valueOf(chk.isChecked()); }
                catch (Exception e) { return null; }
            }
            cur = cur.getParent();
        }
        return null;
    }

    public Boolean clickSwitchNear(String csv) {
        try {
            if (handsPaused()) return Boolean.FALSE;
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null || csv == null) return null;
            traversalFailed = false;
            return clickSwitchNearInRoot(root, csv);
        } catch (Exception e) {
            return null;
        }
    }

    // Post-tap actuation entry for the toggle engine (vc103 Scope B):
    // after a tap, the bridge calls this to work whatever is ACTUALLY
    // on screen now — a Quick Settings detail panel/popup or a
    // Settings screen, in ANY package. It searches the active window
    // first, then every other window (a detail panel can live in its
    // own window), for the kind's label + nearby switch and actuates
    // that switch via clickSwitchNear's neighbourhood logic.
    // Returns "clicked:on" / "clicked:off" (a switch was clicked;
    // the word is its post-click checked state), "none" (no matching
    // switch on any current window), or "error" (a window scan
    // failed, so absence cannot honestly be claimed).
    public String actuateSwitchInCurrentWindow(String csv) {
        try {
            if (handsPaused()) return HANDS_PAUSED_LINE;
            if (csv == null) return "none";
            traversalFailed = false;
            AccessibilityNodeInfo active = null;
            try { active = getRootInActiveWindow(); } catch (Exception ignored) { }
            if (active != null) {
                Boolean r = clickSwitchNearInRoot(active, csv);
                if (r != null) return r.booleanValue() ? "clicked:on" : "clicked:off";
            }
            try {
                java.util.List<AccessibilityWindowInfo> wins = getWindows();
                if (wins != null) {
                    for (AccessibilityWindowInfo w : wins) {
                        if (w == null) continue;
                        AccessibilityNodeInfo root = null;
                        try { root = w.getRoot(); } catch (Exception ignored) { }
                        if (root == null || root == active) continue;
                        Boolean r = clickSwitchNearInRoot(root, csv);
                        if (r != null) return r.booleanValue() ? "clicked:on" : "clicked:off";
                    }
                }
            } catch (Exception ignored) { }
            return traversalFailed ? "error" : "none";
        } catch (Exception e) {
            return "error";
        }
    }

    // ---------- Eyes: wireless-debugging pairing dialog (vc103) ----------
    // Best-effort read of the platform's "Pair device with pairing
    // code" dialog (Settings / system UI): scan every current window's
    // text + content descriptions for the 6-digit pairing code and
    // the "IP address & Port" value, and return them as
    // "code@host:port" (e.g. "123456@192.168.1.10:37123"). Returns
    // null when the dialog is not showing or either value cannot be
    // read — Samsung may protect that window, and a null here only
    // means "not readable this way", never "not on screen". Never
    // throws.
    private void collectAllText(AccessibilityNodeInfo node, java.util.List<String> out, int depth) {
        if (node == null || depth > 30 || out.size() > 400) return;
        try {
            CharSequence t = node.getText();
            if (t != null && t.toString().trim().length() > 0) out.add(t.toString().trim());
            CharSequence d = node.getContentDescription();
            if (d != null && d.toString().trim().length() > 0) out.add(d.toString().trim());
            for (int i = 0; i < node.getChildCount(); i++) {
                collectAllText(node.getChild(i), out, depth + 1);
            }
        } catch (Exception ignored) { }
    }

    public String readPairingDialog() {
        try {
            java.util.List<String> texts = new ArrayList<String>();
            try {
                java.util.List<AccessibilityWindowInfo> wins = getWindows();
                if (wins != null) {
                    for (AccessibilityWindowInfo w : wins) {
                        if (w == null) continue;
                        AccessibilityNodeInfo root = null;
                        try { root = w.getRoot(); } catch (Exception ignored) { }
                        if (root != null) collectAllText(root, texts, 0);
                    }
                }
            } catch (Exception ignored) { }
            if (texts.isEmpty()) {
                try {
                    AccessibilityNodeInfo active = getRootInActiveWindow();
                    if (active != null) collectAllText(active, texts, 0);
                } catch (Exception ignored) { }
            }
            if (texts.isEmpty()) return null;
            StringBuilder sb = new StringBuilder();
            for (String s : texts) {
                if (sb.length() > 0) sb.append("\n");
                sb.append(s);
            }
            String all = sb.toString();
            Matcher cm = Pattern.compile("(?<!\\d)(\\d{6})(?!\\d)").matcher(all);
            if (!cm.find()) return null;
            String code = cm.group(1);
            String hostPort = null;
            Matcher hm = Pattern.compile("((?:\\d{1,3}\\.){3}\\d{1,3})\\s*:\\s*(\\d{2,5})").matcher(all);
            if (hm.find()) {
                hostPort = hm.group(1) + ":" + hm.group(2);
            } else {
                // Fallback shape: the address and the port shown as
                // separate values — pair the address with the one
                // standalone 5-digit number (the 6-digit code cannot
                // match a 5-digit pattern, so it is never the port).
                Matcher im = Pattern.compile("((?:\\d{1,3}\\.){3}\\d{1,3})").matcher(all);
                if (im.find()) {
                    Matcher pm = Pattern.compile("(?<!\\d)(\\d{5})(?!\\d)").matcher(all);
                    if (pm.find()) hostPort = im.group(1) + ":" + pm.group(1);
                }
            }
            if (hostPort == null) return null;
            return code + "@" + hostPort;
        } catch (Exception e) {
            return null;
        }
    }

    // ---------- Hands: type into fields (S3 form-fill) ----------
    /* HUMAN-RESERVED classifier — ONE helper, used by both the set-text
       path below and the structured screen read, so the two can never
       disagree about what Nova must not touch. The classifier judges the
       field's FULL identity, not only node-local words: the node's own
       text / hint / content description, the caller-supplied label
       (setText's label argument), the node's getLabeledBy() text, and
       the paired preceding-text label the structured read computes.
       Matching is by WORD BOUNDARY: identity strings are tokenised on
       non-alphanumerics and single words / multi-word phrases are
       matched as whole tokens / consecutive token sequences — so
       "cardinal" is not "card", "spin" is not "pin", and a notes field
       that merely contains a reserved-looking substring stays ordinary.
       A field is reserved when:
         - node.isPassword() is true, or
         - its inputType carries a password variation
           (TYPE_TEXT_VARIATION_PASSWORD /
           TYPE_TEXT_VARIATION_VISIBLE_PASSWORD /
           TYPE_TEXT_VARIATION_WEB_PASSWORD /
           TYPE_NUMBER_VARIATION_PASSWORD), or
         - its identity carries a password word (password, passcode,
           passphrase, pwd, passwd, passkey; pin classifies PASSWORD
           unless an address/postal context token — address, postal,
           zip, mail, delivery, email (email added closure-3) — is
           present, closure-2 J-A), or
         - its identity marks it as a verification-code field
           (verification, authentication, authenticator, mfa, otp,
           totp, 2fa, the code phrases enter/confirm/login/sign-in/digit/
           authentication/verification/sms/auth/security/confirmation/
           access code, one-time code — "one time" WITHOUT "code" is
           NOT verification, so a "One time donation" label stays
           ordinary — two-factor, two-step, 2-step, digit-code
           shapes, and the bare-code rule in classifyTokens), or
         - its identity marks it as a payment field (cvv, cvv2, cvc,
           cvc2, csc, expiry, expiration (coupon/gift-suppressed),
           exp with a date companion, credit only with a card /
           payment / billing companion, debit, card number, card
           details, credit card, debit card, card expiry, valid thru,
           valid through — a bare "card" alone is NOT payment).
       Identity is judged PER SOURCE (hint, content description,
       labeledBy text, caller label, paired label each on its own;
       an editable node's own text is its value, never identity),
       plus the machine identity: the view-id resource name (see
       reservedKind). NOTE (closure-2, assembly-proof fix): there
       is NO autofill-hints source — AccessibilityNodeInfo exposes
       no autofill-hints accessor (that accessor lives on
       android.view.View), so that closure-1 leg was
       API-impossible and was removed;
       the remaining sources carry classification. (passcode resolves as
       "password" — the password class is checked first; either way
       the field is reserved.)
       The lists are deliberately conservative in the safe direction:
       a false positive only hands a field to the owner; a false negative
       would type a secret.
       FAIL CLOSED: any exception inside this classifier returns a
       RESERVED verdict ("password", so the HUMAN-RESERVED refusal
       fires) — a field whose identity could not be read is never
       waved through as ordinary. The identity readers below therefore
       do NOT swallow exceptions into partial words; they propagate to
       this catch. Returns "password", "verification-code", "payment",
       or null (ordinary — only when the whole identity read cleanly
       and matched nothing). */
    private String reservedKind(AccessibilityNodeInfo node, String callerLabel, String labeledByText, String pairedLabel) {
        try {
            if (node == null) return "password";
            if (node.isPassword()) return "password";
            int variation = node.getInputType() & InputType.TYPE_MASK_VARIATION;
            if (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                    || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                    || variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD) return "password";
            // IDENTITY HYGIENE (J3): identity is built PER SOURCE —
            // each source string is classified on its own, so phrase
            // matching only ever runs within a single source, never
            // across a concatenation of sources. An EDITABLE node's
            // own getText() is its current VALUE, not its identity,
            // and is excluded; a non-editable node's own text IS
            // identity (it is a label or display, not a value).
            List<String> sources = new ArrayList<String>();
            if (!node.isEditable()) sources.add(nodeTextRaw(node));
            sources.add(nodeHintRaw(node));
            sources.add(nodeDescRaw(node));
            sources.add(labeledByTextOf(node));
            sources.add(callerLabel);
            sources.add(labeledByText);
            sources.add(pairedLabel);
            for (String src : sources) {
                if (src == null) continue;
                List<String> tokens = new ArrayList<String>();
                addTokens(tokens, src);
                String kind = classifyTokens(tokens);
                if (kind != null) return kind;
            }
            // MACHINE IDENTITY (J2): the view-id resource name,
            // tokenised on non-alphanumerics AND camelCase
            // (etPassword / card_number both yield identity words).
            String viewKind = classifyTokens(viewIdTokens(node));
            if (viewKind != null) return viewKind;
            return null;
        } catch (Exception e) {
            // FAIL CLOSED — see the classifier comment above: a verdict
            // of "password" makes the HUMAN-RESERVED refusal fire.
            Log.w("NovaA11y", "reserved check failed — failing closed as reserved", e);
            return "password";
        }
    }

    // View-id tokens (J2 + J-C, closure-2): tokenise only the ENTRY
    // name — strip everything up to and including the last '/'
    // (which also removes the "package:id/" prefix) from
    // getViewIdResourceName before tokenising, so a package segment
    // like "otp"/"code" cannot classify every field in an app.
    // Then split on non-alphanumerics and on camelCase boundaries.
    private List<String> viewIdTokens(AccessibilityNodeInfo node) {
        List<String> out = new ArrayList<String>();
        String id = node.getViewIdResourceName();
        if (id == null) return out;
        int slash = id.lastIndexOf('/');
        if (slash >= 0) id = id.substring(slash + 1);
        String spaced = id.replaceAll("([a-z0-9])([A-Z])", "$1 $2").replaceAll("([A-Z]+)([A-Z][a-z])", "$1 $2");
        addTokens(out, spaced);
        return out;
    }

    private boolean hasAnyToken(List<String> tokens, String... words) {
        for (String w : words) { if (hasToken(tokens, w)) return true; }
        return false;
    }

    /* The vocabulary (J1 + closure-2 J-A/J-B), applied to ONE
       identity source's tokens.
       PASSWORD: password / passcode / passphrase / pwd / passwd /
       passkey; PIN RULE (J-A, closure-2 — INVERTED from closure-1):
       a token "pin" classifies PASSWORD unless an address/postal
       context token is present. The exact suppression context is
       the tokens address / postal / zip / mail / delivery / email
       (email added in closure-3, consistent with "mail": an
       "Email PIN" label stays ordinary — the same deliberate trade
       that keeps "Delivery PIN" / "Mail PIN" ordinary, named in
       RESULTS residuals): with one of those present, "pin" does not
       classify here, and the identity falls through to the later
       branches (so a postal "PIN code" is then suppressed by the
       bare-code qualifier list and stays ordinary, and "PIN for
       address" stays ordinary). View-id tokens get the same rule
       (pinField, etPin, txtPIN classify).
       VERIFICATION: tokens verification / otp / totp / 2fa /
       authentication / authenticator / mfa; phrases verification
       code, one time code, sms code, auth code, security code,
       confirmation code, access code, two factor, two step,
       2 step, enter code, confirm code, login code, sign in code,
       digit code, authentication code; DIGIT-CODE SHAPES (J-B): a
       digit / digits token together with a number token or the
       token "number" ("6-digit number", "Enter the 6 digits");
       plus the BARE-CODE RULE: a token "code" classifies
       verification UNLESS an ordinary-code qualifier token is in
       the same identity (promo, promotional, zip, postal,
       discount, coupon, country, area, gift, referral, invite,
       redeem, loyalty, bar, qr, dialing, voucher, sort, employee,
       booking) — a whole-identity "code" always classifies.
       PAYMENT: the tokens cvv2 / cvc2; tokens cvv / cvc / csc /
       debit; phrases card number, card details, credit card,
       debit card, card expiry, valid thru, valid through.
       EXPIRY (J-B): expiry / expiration classify UNLESS a coupon /
       gift qualifier is in the same identity ("Coupon expiry"
       stays ordinary; "Card expiry" still classifies via the
       phrase); "exp" classifies only as a whole identity or with
       a date / month / year companion, under the same qualifier
       suppression; "exp" also takes "card" as a companion
       (closure-3: "Card exp" classifies payment). CREDIT (J-B):
       "credit" classifies only with a
       card / payment / billing companion or as part of "credit
       card" ("Credit score", "Course credit" stay ordinary).
       A bare token "card" alone is NOT payment ("Name on card",
       "Gift card" stay ordinary). */
    private String classifyTokens(List<String> tokens) {
        if (tokens == null || tokens.isEmpty()) return null;
        if (hasToken(tokens, "password") || hasToken(tokens, "passcode")
                || hasToken(tokens, "passphrase") || hasToken(tokens, "pwd")
                || hasToken(tokens, "passwd") || hasToken(tokens, "passkey")) return "password";
        if (hasToken(tokens, "pin")) {
            boolean addrCtx = hasAnyToken(tokens, "address", "postal", "zip", "mail", "delivery", "email");
            if (!addrCtx) return "password";
        }
        if (hasToken(tokens, "cvv2") || hasToken(tokens, "cvc2")) return "payment";
        boolean digitShape = (hasToken(tokens, "digit") || hasToken(tokens, "digits"))
                && (hasToken(tokens, "number") || hasNumericToken(tokens));
        if (hasToken(tokens, "verification") || hasToken(tokens, "otp") || hasToken(tokens, "totp") || hasToken(tokens, "2fa")
                || hasToken(tokens, "authentication") || hasToken(tokens, "authenticator") || hasToken(tokens, "mfa")
                || hasPhrase(tokens, "verification", "code")
                || hasPhrase(tokens, "one", "time", "code")
                || hasPhrase(tokens, "sms", "code") || hasPhrase(tokens, "auth", "code")
                || hasPhrase(tokens, "security", "code") || hasPhrase(tokens, "confirmation", "code")
                || hasPhrase(tokens, "access", "code") || hasPhrase(tokens, "two", "factor")
                || hasPhrase(tokens, "two", "step")
                || hasPhrase(tokens, "2", "step")
                || hasPhrase(tokens, "enter", "code") || hasPhrase(tokens, "confirm", "code")
                || hasPhrase(tokens, "login", "code") || hasPhrase(tokens, "sign", "in", "code")
                || hasPhrase(tokens, "digit", "code") || hasPhrase(tokens, "authentication", "code")
                || digitShape) return "verification-code";
        if (hasToken(tokens, "code")) {
            if (tokens.size() == 1) return "verification-code";
            if (!hasAnyToken(tokens, "promo", "promotional", "zip", "postal", "discount", "coupon",
                    "country", "area", "gift", "referral", "invite", "redeem", "loyalty", "bar", "qr", "dialing",
                    "voucher", "sort", "employee", "booking")) return "verification-code";
        }
        boolean expirySuppressed = hasAnyToken(tokens, "coupon", "gift");
        boolean expiryTok = (hasToken(tokens, "expiry") || hasToken(tokens, "expiration")) && !expirySuppressed;
        boolean expTok = hasToken(tokens, "exp") && !expirySuppressed
                && (tokens.size() == 1 || hasAnyToken(tokens, "date", "month", "year", "card"));
        boolean creditTok = hasToken(tokens, "credit")
                && (hasAnyToken(tokens, "card", "payment", "billing") || hasPhrase(tokens, "credit", "card"));
        if (hasToken(tokens, "cvv") || hasToken(tokens, "cvc") || hasToken(tokens, "csc")
                || expiryTok || expTok || creditTok || hasToken(tokens, "debit")
                || hasPhrase(tokens, "card", "number") || hasPhrase(tokens, "card", "details")
                || hasPhrase(tokens, "credit", "card") || hasPhrase(tokens, "debit", "card")
                || hasPhrase(tokens, "card", "expiry")
                || hasPhrase(tokens, "valid", "thru") || hasPhrase(tokens, "valid", "through")) return "payment";
        return null;
    }

    private boolean hasNumericToken(List<String> tokens) {
        for (String t : tokens) {
            if (t == null || t.isEmpty()) continue;
            boolean allDigits = true;
            for (int i = 0; i < t.length(); i++) { if (!Character.isDigit(t.charAt(i))) { allDigits = false; break; } }
            if (allDigits) return true;
        }
        return false;
    }

    // Word-boundary tokenisation: split on non-alphanumerics, lower-case.
    private void addTokens(List<String> out, String s) {
        if (s == null) return;
        String[] parts = s.toLowerCase().split("[^a-z0-9]+");
        for (String p : parts) { if (p.length() > 0) out.add(p); }
    }

    private boolean hasToken(List<String> tokens, String word) {
        for (String t : tokens) { if (t.equals(word)) return true; }
        return false;
    }

    // A phrase matches only as CONSECUTIVE tokens, in order.
    private boolean hasPhrase(List<String> tokens, String... phrase) {
        if (phrase.length == 0 || tokens.size() < phrase.length) return false;
        for (int i = 0; i + phrase.length <= tokens.size(); i++) {
            boolean ok = true;
            for (int j = 0; j < phrase.length; j++) { if (!tokens.get(i + j).equals(phrase[j])) { ok = false; break; } }
            if (ok) return true;
        }
        return false;
    }

    /* Identity readers for the classifier. These deliberately do NOT
       catch exceptions: a partial identity read must reach the
       classifier's fail-closed catch, never classify as ordinary. */
    private String nodeTextRaw(AccessibilityNodeInfo node) {
        CharSequence t = node.getText();
        return t == null ? "" : t.toString();
    }

    private String nodeHintRaw(AccessibilityNodeInfo node) {
        if (Build.VERSION.SDK_INT >= 26) {
            CharSequence h = node.getHintText();
            if (h != null) return h.toString();
        }
        return "";
    }

    private String nodeDescRaw(AccessibilityNodeInfo node) {
        CharSequence d = node.getContentDescription();
        return d == null ? "" : d.toString();
    }

    // The text of the node that labels this one (getLabeledBy), or "".
    private String labeledByTextOf(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo lb = node.getLabeledBy();
        if (lb == null) return "";
        CharSequence lt = lb.getText();
        if (lt != null && lt.toString().trim().length() > 0) return lt.toString().trim();
        CharSequence ld = lb.getContentDescription();
        return ld == null ? "" : ld.toString().trim();
    }

    private String nodeHint(AccessibilityNodeInfo node) {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                CharSequence h = node.getHintText();
                if (h != null && h.toString().trim().length() > 0) return h.toString().trim();
            }
        } catch (Exception ignored) { }
        return "";
    }

    // First editable node at or below `node` (mirrors findCheckable).
    private AccessibilityNodeInfo findEditable(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 12) return null;
        try {
            if (node.isEditable()) return node;
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo f = findEditable(node.getChild(i), depth + 1);
                if (f != null) return f;
            }
        } catch (Exception e) { if (depth == 0) { traversalFailed = true; Log.w("NovaA11y", "editable traversal failed at root", e); } }
        return null;
    }

    /* A bounded snapshot of the screen for target resolution: every
       node in traversal order, each node's PAIRED label (the same
       pairing collectStructured computes: getLabeledBy() text first,
       then — for non-editable nodes — its own text / description, then
       the nearest preceding visible text, then hint / description),
       and the editable nodes in order. */
    private void collectTargets(AccessibilityNodeInfo node, List<AccessibilityNodeInfo> order,
                                Map<AccessibilityNodeInfo, String> paired,
                                Map<AccessibilityNodeInfo, String> pairedKind,
                                List<AccessibilityNodeInfo> editables, String[] lastText, String[] lastKind, int depth) {
        if (node == null || depth > 30 || order.size() > 300) return;
        try {
            // VISIBILITY (J-H): invisible nodes are skipped.
            if (!node.isVisibleToUser()) return;
            order.add(node);
            String ownText = "";
            CharSequence t = node.getText();
            if (t != null) ownText = t.toString().trim();
            String ownDesc = "";
            CharSequence d = node.getContentDescription();
            if (d != null) ownDesc = d.toString().trim();
            boolean editable = node.isEditable();
            String lbText = "";
            try { lbText = labeledByTextOf(node); } catch (Exception ignored) { }
            String pl = lbText;
            if (pl.isEmpty() && !editable && !ownText.isEmpty()) pl = ownText;
            if (pl.isEmpty() && !editable && !ownDesc.isEmpty()) pl = ownDesc;
            if (pl.isEmpty()) pl = lastText[0];
            if (pl.isEmpty()) pl = nodeHint(node);
            if (pl.isEmpty()) pl = ownDesc;
            paired.put(node, pl);
            // KIND-CARRY (closure-3, fix 1): an editable node's
            // inherited kind is the lastKind in force BEFORE this
            // node — the verdict of the most recent non-editable
            // node — recorded in the pairedKind map alongside the
            // paired label, so setText's refusal can use the
            // EFFECTIVE classification (own verdict OR inherited
            // kind) even though the reserved label's raw text never
            // became the paired label.
            if (editable) { editables.add(node); pairedKind.put(node, lastKind[0]); }
            // IDENTITY HYGIENE (J3) + EXEMPTION REMOVED (J-E,
            // closure-2) + KIND-CARRY (closure-3): lastText updates
            // ONLY from a non-editable node's text, and never from
            // a reserved-classified node's text. reservedKind runs
            // for EVERY non-editable node before its text may
            // become lastText — there is no label-node /
            // non-interesting exemption any more. Ordinary labels
            // still pair (reservedKind returning null is the
            // ordinary verdict); a classified node's contents never
            // become a label — instead its KIND updates lastKind
            // here, wherever lastText would update. DIGIT GUARD
            // (closure-3): text carrying a run of 4+ digits never
            // becomes lastText either; the kind still carries.
            if (!editable && !ownText.isEmpty()) {
                String rk = reservedKind(node, null, lbText, pl);
                lastKind[0] = rk;
                if (rk == null && !hasDigitRun4(ownText)) lastText[0] = ownText;
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                collectTargets(node.getChild(i), order, paired, pairedKind, editables, lastText, lastKind, depth + 1);
            }
        } catch (Exception e) { if (depth == 0) { traversalFailed = true; Log.w("NovaA11y", "target snapshot failed at root", e); } }
    }

    private String currentTextOf(AccessibilityNodeInfo node) {
        try {
            node.refresh();
            CharSequence now = node.getText();
            return now == null ? "" : now.toString();
        } catch (Exception e) { return ""; }
    }

    // Node signature for cross-traversal matching (J4 + J-H,
    // closure-2): node object identity (==) does NOT survive
    // separate traversals of the same screen — each getChild() call
    // can hand back a fresh instance — so a node found by one
    // traversal is located inside a snapshot from another by its
    // className + bounds + view-id resource name signature (the
    // view-id, when present, rides alongside className+bounds).
    private String nodeSignature(AccessibilityNodeInfo node) {
        if (node == null) return "";
        String cls = "";
        try { CharSequence cn = node.getClassName(); if (cn != null) cls = cn.toString(); } catch (Exception ignored) { }
        String vid = "";
        try { String v = node.getViewIdResourceName(); if (v != null) vid = v; } catch (Exception ignored) { }
        android.graphics.Rect r = new android.graphics.Rect();
        try { node.getBoundsInScreen(r); } catch (Exception ignored) { }
        return cls + "|" + r.left + "," + r.top + "," + r.right + "," + r.bottom + "|" + vid;
    }

    // The paired label of `target` re-derived from a FRESH snapshot
    // built by the same machinery (collectTargets) the labelled path
    // and the structured read use (J9), located by signature (J4).
    // Returns "" when the target cannot be located in the snapshot.
    private String freshPairedLabel(AccessibilityNodeInfo root, AccessibilityNodeInfo target) {
        if (root == null || target == null) return "";
        List<AccessibilityNodeInfo> order = new ArrayList<AccessibilityNodeInfo>();
        Map<AccessibilityNodeInfo, String> paired = new IdentityHashMap<AccessibilityNodeInfo, String>();
        Map<AccessibilityNodeInfo, String> pairedKind = new IdentityHashMap<AccessibilityNodeInfo, String>();
        List<AccessibilityNodeInfo> editables = new ArrayList<AccessibilityNodeInfo>();
        String[] lt = new String[]{""};
        String[] lk = new String[]{null};
        collectTargets(root, order, paired, pairedKind, editables, lt, lk, 0);
        String sig = nodeSignature(target);
        for (AccessibilityNodeInfo n : order) {
            if (nodeSignature(n).equals(sig)) {
                String pl = paired.get(n);
                return pl == null ? "" : pl;
            }
        }
        return "";
    }

    // The paired KIND of `target` re-derived from a FRESH snapshot
    // by the same machinery (closure-3, fix 1): the reservedKind
    // verdict the target INHERITS from the most recent preceding
    // non-editable node, or null when that node was ordinary (or
    // there was none). This is the kind half of freshPairedLabel —
    // the reserved label's raw text is never returned, only its
    // classification, so setText's refusal can use the effective
    // classification without the text ever pairing.
    private String freshPairedKind(AccessibilityNodeInfo root, AccessibilityNodeInfo target) {
        if (root == null || target == null) return null;
        List<AccessibilityNodeInfo> order = new ArrayList<AccessibilityNodeInfo>();
        Map<AccessibilityNodeInfo, String> paired = new IdentityHashMap<AccessibilityNodeInfo, String>();
        Map<AccessibilityNodeInfo, String> pairedKind = new IdentityHashMap<AccessibilityNodeInfo, String>();
        List<AccessibilityNodeInfo> editables = new ArrayList<AccessibilityNodeInfo>();
        String[] lt = new String[]{""};
        String[] lk = new String[]{null};
        collectTargets(root, order, paired, pairedKind, editables, lt, lk, 0);
        String sig = nodeSignature(target);
        for (AccessibilityNodeInfo n : order) {
            if (nodeSignature(n).equals(sig)) {
                return pairedKind.get(n);
            }
        }
        return null;
    }

    /* Type `text` into the field identified by `label` (empty label = the
       currently focused field). TARGET IDENTITY: when a label was
       supplied, the target is resolved from the paired-label snapshot —
       an editable whose paired label EXACTLY equals the requested label
       (pairing-based, never substring: a job for "Name" must not land
       in a "Username" field). More than one exact match is AMBIGUOUS
       and blocks. When no exact paired match exists, resolution prefers
       the matched label node's nearest following editable in traversal
       order, then the first editable in the matched node's ancestor
       subtree (the old fallback) — and whatever that yields is verified
       afterwards: if the target's paired label does not exactly equal
       the requested label, the result is BLOCKED and nothing is typed.
       The reserved check runs BEFORE any action is performed on the
       node: a reserved field is never focused, never set, never pasted
       into — the refusal is returned and nothing is typed. Otherwise
       ACTION_SET_TEXT first, verified by re-reading the node's text.
       PASTE FALLBACK DISCIPLINE: the clipboard + ACTION_PASTE fallback
       runs ONLY when ACTION_SET_TEXT did not act at all (it returned
       false AND the field is unchanged) — never merely because the
       held value differs by formatting (a formatted-but-filled field
       is reported SENT-UNCONFIRMED by the honest path below, with no
       paste on top). CLIPBOARD SAFETY: ACTION_PASTE never runs unless
       THIS call successfully wrote the clip (a null ClipboardManager
       or a failed write means no paste — pasting whatever the owner last
       copied, plausibly a password-manager or SMS-code copy, is the
       failure this guards); the owner's previous clip is snapshotted
       before overwriting and — only when that snapshot positively
       succeeded, and only after the post-paste re-read settles —
       restored after the attempt, or cleared with an empty clip when
       there was none; when the snapshot read failed, the clipboard
       is left completely untouched after the paste and the result
       says so. ACTION_PASTE's own return value is checked. The
       reserved check is re-run on the target immediately before
       ACTION_PASTE, with identity re-derived from a fresh snapshot. Return
       prefixes: OK: (confirmed in the field), SENT-UNCONFIRMED: (sent
       but the re-read does not confirm it holds), HUMAN-RESERVED:,
       BLOCKED:. */
    public String setText(String label, String text) {
        return setTextImpl(label, text, false, null);
    }

    /* SCOPED CREDENTIAL ENTRY (owner law 2026-11-15 15:39 EST,
       mirroring PC v1.12.2 DRIVE): the HUMAN-RESERVED stop is lifted
       ONLY on this path — the caller (NovaBridge.typeTextCredential)
       has already verified the value's source scope is the owner's
       job envelope ("job"), his vault ("vault") or his own chat
       message ("chat"). Every other path keeps refusing via the
       plain setText above. Confirmed fills return OK-SCOPED: and
       sent-but-unconfirmed fills return SENT-UNCONFIRMED-SCOPED:,
       each naming the field kind and the scope; BLOCKED: results
       are unchanged. */
    public String setTextScoped(String label, String text, String scope) {
        return setTextImpl(label, text, true, scope);
    }

    private String setTextImpl(String label, String text, boolean scoped, String scope) {
        if (handsPaused()) return HANDS_PAUSED_LINE;
        String scopeName = scope == null ? "" : scope;
        AccessibilityNodeInfo root = rootOrNull();
        if (root == null) return "BLOCKED: No active window. Enable Nova hands and eyes first.";
        // EMPTY GUARD (J7): empty / whitespace-only text is rejected
        // here, in the service, so NO caller (executor, batch, or any
        // future one) can clear a field through this path.
        if (text == null || text.trim().isEmpty()) return "BLOCKED: I was given empty text to type \u2014 typing it would clear the field, so I did not type anything.";
        String want = label == null ? "" : label.trim();
        traversalFailed = false;
        AccessibilityNodeInfo target = null;
        String pairedTarget = "";
        String pairedKindTarget = null;
        if (want.isEmpty()) {
            AccessibilityNodeInfo focused = null;
            try { focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT); } catch (Exception ignored) { }
            if (focused != null) target = findEditable(focused, 0);
            if (target != null) {
                // FOCUSED-FIELD IDENTITY (J9): the paired label comes
                // from the same snapshot machinery (collectTargets)
                // the labelled path uses, located by signature — so
                // setText and collectStructured cannot disagree about
                // this field's identity on the same screen.
                // KIND-CARRY (closure-3): the inherited kind comes
                // from the same machinery (freshPairedKind).
                pairedTarget = freshPairedLabel(root, target);
                pairedKindTarget = freshPairedKind(root, target);
                if (pairedTarget.isEmpty()) pairedTarget = nodeHint(target);
            }
        } else {
            List<AccessibilityNodeInfo> order = new ArrayList<AccessibilityNodeInfo>();
            Map<AccessibilityNodeInfo, String> paired = new IdentityHashMap<AccessibilityNodeInfo, String>();
            Map<AccessibilityNodeInfo, String> pairedKind = new IdentityHashMap<AccessibilityNodeInfo, String>();
            List<AccessibilityNodeInfo> editables = new ArrayList<AccessibilityNodeInfo>();
            String[] lastText = new String[]{""};
            String[] lastKind = new String[]{null};
            collectTargets(root, order, paired, pairedKind, editables, lastText, lastKind, 0);
            List<AccessibilityNodeInfo> exact = new ArrayList<AccessibilityNodeInfo>();
            for (AccessibilityNodeInfo e : editables) {
                String pl = paired.get(e);
                if (pl != null && pl.equalsIgnoreCase(want)) exact.add(e);
            }
            if (exact.size() > 1) {
                return "BLOCKED: AMBIGUOUS — the label '" + want + "' matches " + exact.size() + " editable fields on this screen, so I did not type into any of them. Name the field more exactly, or tap the right field first and ask again with no label.";
            }
            if (exact.size() == 1) {
                target = exact.get(0);
            } else {
                AccessibilityNodeInfo named = findByText(root, want);
                if (named != null) {
                    // Preference: the nearest following editable in
                    // traversal order after the matched label node (the
                    // snapshot already holds any getLabeledBy() target
                    // as an exact paired match above, so that door was
                    // tried first), then the ancestor-subtree fallback.
                    // RESOLUTION IDENTITY (J4): locate the searched
                    // label node inside the snapshot by SIGNATURE
                    // (className + bounds), not by reference identity
                    // (==) — findByText traversed separately, so its
                    // instance is not the snapshot's instance.
                    String namedSig = nodeSignature(named);
                    int namedIdx = -1;
                    for (int i = 0; i < order.size(); i++) { if (nodeSignature(order.get(i)).equals(namedSig)) { namedIdx = i; break; } }
                    if (namedIdx >= 0) {
                        for (int j = namedIdx + 1; j < order.size(); j++) {
                            try { if (order.get(j).isEditable()) { target = order.get(j); break; } } catch (Exception ignored) { }
                        }
                    }
                    if (target == null) target = findEditable(named, 0);
                    AccessibilityNodeInfo cur = named;
                    for (int up = 0; up < 4 && target == null && cur != null; up++) {
                        cur = cur.getParent();
                        if (cur != null) target = findEditable(cur, 0);
                    }
                }
            }
            if (target == null) {
                if (traversalFailed) return "BLOCKED: The screen scan failed while looking for a field to type into — I can't honestly say it isn't there. Try again.";
                return "BLOCKED: I could not find an editable field matching '" + want + "' on the current screen.";
            }
            String pl2 = paired.get(target);
            if (pl2 != null) { pairedTarget = pl2; pairedKindTarget = pairedKind.get(target); }
            else {
                // ANCESTOR-TIER IDENTITY (J-G, closure-2): a target
                // from the findEditable / ancestor-subtree fallback
                // is a cross-traversal instance, so the
                // IdentityHashMap lookup above misses it — resolve
                // its paired label via freshPairedLabel (the
                // signature machinery) instead, before the
                // labeledBy / hint fallbacks. KIND-CARRY
                // (closure-3): its inherited kind resolves via
                // freshPairedKind on the same machinery.
                pairedTarget = freshPairedLabel(root, target);
                pairedKindTarget = freshPairedKind(root, target);
                if (pairedTarget.isEmpty()) {
                    try { pairedTarget = labeledByTextOf(target); } catch (Exception ignored) { pairedTarget = ""; }
                }
                if (pairedTarget.isEmpty()) pairedTarget = nodeHint(target);
            }
            // TARGET IDENTITY — exact, pairing-based (never substring).
            if (!pairedTarget.equalsIgnoreCase(want)) {
                return "BLOCKED: The field I found for '" + want + "' is labelled '" + (pairedTarget.isEmpty() ? "(no label I can read)" : pairedTarget) + "', not '" + want + "' — I did not type into it, because it may be the wrong field.";
            }
        }
        if (target == null) {
            if (traversalFailed) return "BLOCKED: The screen scan failed while looking for a field to type into — I can't honestly say it isn't there. Try again.";
            return "BLOCKED: No field is focused right now, and no field was named — there is nowhere to type.";
        }
        String display = want.isEmpty() ? pairedTarget : want;
        if (want.isEmpty() && display.isEmpty()) display = nodeHint(target);
        if (display.isEmpty()) display = "the focused field";
        String lbText = "";
        try { lbText = labeledByTextOf(target); } catch (Exception ignored) { lbText = ""; }
        // EFFECTIVE CLASSIFICATION (closure-3, fix 1): the node's
        // own reservedKind verdict (own sources + paired label text)
        // OR, when that is null, the inherited paired kind — a field
        // labelled only by a preceding reserved label node is
        // refused here even though that label's text never paired.
        String reserved = reservedKind(target, want, lbText, pairedTarget);
        if (reserved == null) reserved = pairedKindTarget;
        // Kind named in scoped-mode results: the reserved kind when
        // the field classified reserved, "ordinary" otherwise.
        String resultKind = reserved != null ? reserved : "ordinary";
        if (reserved != null && !scoped) {
            return "HUMAN-RESERVED: '" + display + "' is a " + reserved + " field — Nova never types into those. That one is yours to fill; everything around it can still be done.";
        }
        try { if (!target.isFocused()) target.performAction(AccessibilityNodeInfo.ACTION_FOCUS); } catch (Exception ignored) { }
        String beforeText = currentTextOf(target);
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        boolean acted = false;
        try { acted = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args); } catch (Exception ignored) { }
        if (holdsValue(target, text)) {
            if (scoped) return "OK-SCOPED: Typed into '" + display + "' (" + resultKind + " field, scope=" + scopeName + ") and confirmed the field now holds the value.";
            return "OK: Typed into '" + display + "' and confirmed the field now holds the value.";
        }
        boolean pasteReturned = false;
        // CONFIRMATION (J5): a false-returning ACTION_SET_TEXT whose
        // field nevertheless CHANGED is a sent-but-unconfirmed fill,
        // not a refusal — track the change before deciding.
        boolean changedAfterSet = !currentTextOf(target).equals(beforeText);
        String clipboardNote = "";
        if (!acted && !changedAfterSet && currentTextOf(target).equals(beforeText)) {
            // Paste ONLY because ACTION_SET_TEXT did not act at all.
            // PASTE RE-CHECK (J9): identity is re-derived from a FRESH
            // snapshot (freshPairedLabel) plus a fresh labeledBy read,
            // never from the pre-action captures.
            String freshPaired = freshPairedLabel(root, target);
            String freshLb = "";
            try { freshLb = labeledByTextOf(target); } catch (Exception ignored) { freshLb = ""; }
            String effPaired = freshPaired.isEmpty() ? pairedTarget : freshPaired;
            // EFFECTIVE CLASSIFICATION (closure-3): the pre-paste
            // re-check also inherits the FRESH paired kind.
            String reservedBeforePaste = reservedKind(target, want, freshLb, effPaired);
            if (reservedBeforePaste == null) reservedBeforePaste = freshPairedKind(root, target);
            if (reservedBeforePaste != null && !scoped) {
                return "HUMAN-RESERVED: '" + display + "' is a " + reservedBeforePaste + " field — Nova never types into those. That one is yours to fill; everything around it can still be done.";
            }
            if (reservedBeforePaste != null) resultKind = reservedBeforePaste;
            ClipboardManager cm = null;
            try { cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE); } catch (Exception ignored) { }
            boolean clipWritten = false;
            ClipData prevClip = null;
            boolean hadPrevClip = false;
            // CLIPBOARD SAFETY (J6): the pre-paste snapshot must
            // POSITIVELY succeed for a later restore/clear to be
            // allowed; a failed/thrown snapshot read is recorded as
            // such, distinct from "there was no previous clip".
            boolean snapshotOk = false;
            if (cm != null) {
                try { prevClip = cm.getPrimaryClip(); snapshotOk = true; hadPrevClip = prevClip != null; } catch (Exception e) { snapshotOk = false; }
                try { cm.setPrimaryClip(ClipData.newPlainText("nova-type", text)); clipWritten = true; } catch (Exception ignored) { clipWritten = false; }
            }
            if (clipWritten) {
                // PASTE COMPLETION (J6): ACTION_PASTE's own return
                // value is checked — a refused paste is not a paste.
                try { pasteReturned = target.performAction(AccessibilityNodeInfo.ACTION_PASTE); } catch (Exception ignored) { pasteReturned = false; }
                // PASTE SETTLE (J-I, closure-2): poll holdsValue
                // over a bounded window (~200ms steps, ~1.4s total)
                // before deciding — the value is stably held when a
                // poll confirms it, stably refused when the window
                // expires without it. The clipboard restore/clear
                // below runs ONLY after that settle.
                boolean pasteHolds = false;
                // PASTE EDGE (closure-3, fix 7): an INTERRUPTED
                // settle poll is UNCONFIRMED — it is not a stable
                // refusal, so no clear attempt runs and no "stably
                // refused" claim is made; the result falls through
                // to the SENT-UNCONFIRMED branch with this note.
                boolean settleInterrupted = false;
                if (pasteReturned) {
                    for (int poll = 0; poll < 8; poll++) {
                        if (holdsValue(target, text)) { pasteHolds = true; break; }
                        if (poll < 7) { try { Thread.sleep(200); } catch (InterruptedException ie) { settleInterrupted = true; break; } }
                    }
                }
                if (settleInterrupted && !pasteHolds) {
                    clipboardNote += " Note: the paste settle check was interrupted, so whether the paste held is unconfirmed — I did not clear the field and I am not claiming it was stably refused.";
                }
                if (snapshotOk) {
                    // Restore the owner's previous clip, or clear ours.
                    // NEVER SWALLOWED (J-I): a failed restore/clear
                    // appends a clipboard note to the result string.
                    try {
                        if (hadPrevClip && prevClip != null) cm.setPrimaryClip(prevClip);
                        else cm.setPrimaryClip(ClipData.newPlainText("", ""));
                    } catch (Exception clipErr) {
                        clipboardNote += " Note: restoring/clearing the clipboard after pasting failed (" + clipErr.getMessage() + ") — the clipboard may still hold the typed text, so check it before copying anything else.";
                    }
                } else {
                    // Snapshot failed: leave the clipboard COMPLETELY
                    // untouched after the paste (no restore, and no
                    // empty-clip write either) and say so in the result.
                    clipboardNote = " Note: the previous clipboard contents could not be read before pasting, so the clipboard was left exactly as the paste left it — nothing was restored or cleared.";
                }
                if (!pasteHolds && pasteReturned && !settleInterrupted) {
                    // The paste never held (and the settle was not
                    // interrupted): attempt to clear the field via
                    // ACTION_SET_TEXT with empty text on the same
                    // node, and note the attempt's outcome.
                    // CLEAR CLAIM VERIFIED (closure-3, fix 7): the
                    // "cleared" claim is made ONLY after re-reading
                    // the field and finding it empty; a clear whose
                    // re-read does not show empty is noted as
                    // unconfirmed, never claimed.
                    try {
                        Bundle clearArgs = new Bundle();
                        clearArgs.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "");
                        boolean clearActed = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, clearArgs);
                        if (clearActed) {
                            String afterClear = currentTextOf(target);
                            clipboardNote += afterClear.isEmpty()
                                ? " Note: the paste did not hold, so I cleared the field again with an empty set-text, and the re-read confirms the field is empty."
                                : " Note: the paste did not hold, and I attempted to clear the field again, but the re-read does not show it empty, so the clear is unconfirmed.";
                        } else {
                            clipboardNote += " Note: the paste did not hold, and my attempt to clear the field again was refused by Android.";
                        }
                    } catch (Exception clearErr) {
                        clipboardNote += " Note: the paste did not hold, and my attempt to clear the field again failed (" + clearErr.getMessage() + ").";
                    }
                }
                if (pasteHolds) {
                    if (scoped) return "OK-SCOPED: Typed into '" + display + "' (" + resultKind + " field, scope=" + scopeName + ") and confirmed the field now holds the value." + clipboardNote;
                    return "OK: Typed into '" + display + "' and confirmed the field now holds the value." + clipboardNote;
                }
            }
        }
        if (holdsValue(target, text)) {
            if (scoped) return "OK-SCOPED: Typed into '" + display + "' (" + resultKind + " field, scope=" + scopeName + ") and confirmed the field now holds the value." + clipboardNote;
            return "OK: Typed into '" + display + "' and confirmed the field now holds the value." + clipboardNote;
        }
        if (acted || pasteReturned || changedAfterSet) {
            if (scoped) return "SENT-UNCONFIRMED-SCOPED: I sent the text to '" + display + "' (" + resultKind + " field, scope=" + scopeName + ") but could not confirm the field holds it — check the field before relying on it." + clipboardNote;
            return "SENT-UNCONFIRMED: I sent the text to '" + display + "' but could not confirm the field holds it — check the field before relying on it." + clipboardNote;
        }
        return "BLOCKED: I found '" + display + "' but Android refused to put text into it." + clipboardNote;
    }

    // Confirmation normalisation (J5): strip non-alphanumerics and
    // lower-case, so a formatted-but-correct fill (a phone number the
    // app displays with spaces/dashes, a grouped card-style display)
    // still confirms as holding the value that was sent.
    private String normalizeValue(String v) {
        if (v == null) return "";
        return v.toLowerCase().replaceAll("[^a-z0-9]", "");
    }

    private boolean holdsValue(AccessibilityNodeInfo node, String text) {
        try {
            node.refresh();
            CharSequence now = node.getText();
            if (now == null) return false;
            String wantNorm = normalizeValue(text);
            return wantNorm.length() > 0 && normalizeValue(now.toString()).equals(wantNorm);
        } catch (Exception e) { return false; }
    }

    // ---------- Eyes: structured screen read (S3) ----------
    /* A machine-parseable companion to the flat readScreen() above (whose
       only change is the J8 masking in collect: reserved nodes' text
       never rides either read). One FIELD line per interesting node — editable,
       clickable, checkable, or explicitly labelled by another node — in
       traversal order:
         FIELD idx=3 class=EditText editable=1 reserved=none label="Email" hint="you@example.com" text="" bounds=120,640,960,720
       Values are quoted with backslash, quote and newline escaped.
       Label pairing: the node's getLabeledBy() text first; for editable
       nodes then the nearest preceding visible text in traversal order,
       then the node's own hint / content description; for other nodes
       their own text / content description before the preceding text.
       reserved= carries the same classifier the set-text path enforces.
       Bounded at ~120 lines / ~6000 chars with an honest TRUNCATED line. */
    public String readScreenStructured() {
        AccessibilityNodeInfo root = rootOrNull();
        if (root == null) return "BLOCKED: No active window to read. Make sure Nova hands and eyes is enabled.";
        List<String> lines = new ArrayList<String>();
        traversalFailed = false;
        String[] lastText = new String[]{""};
        String[] lastKind = new String[]{null};
        int[] count = new int[]{0};
        boolean[] truncated = new boolean[]{false};
        collectStructured(root, lines, lastText, lastKind, count, 0, truncated);
        if (lines.isEmpty() && traversalFailed) return "BLOCKED: I tried to read the screen but the scan itself failed — the window's contents could not be traversed. That is different from an empty screen; try again, or reopen the app in front.";
        StringBuilder sb = new StringBuilder("OK: structured screen read");
        boolean truncatedShown = false;
        for (String line : lines) {
            if (sb.length() + line.length() + 1 > 6000) { sb.append("\nTRUNCATED: the screen has more fields than this read shows."); truncatedShown = true; break; }
            sb.append("\n").append(line);
        }
        // TRUNCATED honesty: the marker also fires when the 120-node
        // cap or the depth cap cut collection, not only on the
        // char-budget overflow above.
        if (truncated[0] && !truncatedShown) sb.append("\nTRUNCATED: the screen has more fields than this read shows.");
        return sb.toString();
    }

    private void collectStructured(AccessibilityNodeInfo node, List<String> lines, String[] lastText, String[] lastKind, int[] count, int depth, boolean[] truncated) {
        if (node == null) return;
        if (depth > 30) { truncated[0] = true; return; }
        if (count[0] >= 120) { truncated[0] = true; return; }
        try {
            // VISIBILITY (J-H): invisible nodes are skipped.
            if (!node.isVisibleToUser()) return;
            String ownText = "";
            CharSequence t = node.getText();
            if (t != null) ownText = t.toString().trim();
            String ownDesc = "";
            CharSequence d = node.getContentDescription();
            if (d != null) ownDesc = d.toString().trim();
            boolean editable = node.isEditable();
            boolean interesting = editable || node.isClickable() || node.isCheckable() || node.getLabeledBy() != null;
            String reservedForLastText = null;
            // KIND-CARRY (closure-3, fix 1): the kind inherited from
            // the most recent preceding non-editable node, captured
            // BEFORE this node is processed.
            String inheritedKind = lastKind[0];
            if (interesting) {
                String label = "";
                String lbText = "";
                AccessibilityNodeInfo lb = node.getLabeledBy();
                if (lb != null) {
                    CharSequence lt = lb.getText();
                    if (lt != null) label = lt.toString().trim();
                    if (label.isEmpty()) { CharSequence ld = lb.getContentDescription(); if (ld != null) label = ld.toString().trim(); }
                    lbText = label;
                }
                if (label.isEmpty() && !editable && !ownText.isEmpty()) label = ownText;
                if (label.isEmpty() && !editable && !ownDesc.isEmpty()) label = ownDesc;
                // PRINTED LABEL (closure-3): when the pairing node
                // classified RESERVED (inheritedKind != null), the
                // printed label is the KIND-DERIVED label — the
                // kind's own name — never the reserved node's raw
                // text and never an earlier ordinary pairing text.
                // When it classified ordinary, lastText prints as
                // before.
                if (label.isEmpty() && editable && inheritedKind != null) label = inheritedKind;
                if (label.isEmpty()) label = lastText[0];
                if (label.isEmpty()) label = nodeHint(node);
                if (label.isEmpty()) label = ownDesc;
                android.graphics.Rect r = new android.graphics.Rect();
                node.getBoundsInScreen(r);
                String cls = "";
                CharSequence cn = node.getClassName();
                if (cn != null) { cls = cn.toString(); int dot = cls.lastIndexOf('.'); if (dot >= 0) cls = cls.substring(dot + 1); }
                String ownReserved = reservedKind(node, null, lbText, label);
                // EFFECTIVE CLASSIFICATION (closure-3): own verdict
                // OR the inherited kind — masking and the reserved=
                // flag both use the effective verdict.
                String reserved = ownReserved != null ? ownReserved : (editable ? inheritedKind : null);
                reservedForLastText = ownReserved;
                StringBuilder line = new StringBuilder("FIELD idx=");
                line.append(count[0]);
                line.append(" class=").append(cls);
                line.append(" editable=").append(editable ? "1" : "0");
                // CLICKABLE FLAG (P-B, closure-2): the structured
                // FIELD line carries whether this node is clickable,
                // so the page's submit resolution can restrict its
                // exact matches to clickable lines.
                line.append(" clickable=").append(node.isClickable() ? "1" : "0");
                line.append(" reserved=").append(reserved == null ? "none" : reserved);
                // PAN MASKING (J-F): label/hint/text values pass
                // through maskDigitRuns before riding this read.
                line.append(" label=\"").append(escField(maskDigitRuns(label))).append("\"");
                line.append(" hint=\"").append(escField(maskDigitRuns(nodeHint(node)))).append("\"");
                // STRUCTURED-READ REDACTION: a reserved field's contents
                // never ride this read — text is masked to "" whenever
                // reserved != none (the reserved= flag and label still
                // print, so the field's existence and kind stay visible).
                line.append(" text=\"").append(escField(reserved == null ? maskDigitRuns(ownText) : "")).append("\"");
                if (node.isCheckable()) line.append(" checked=").append(node.isChecked() ? "1" : "0");
                line.append(" selected=").append(node.isSelected() ? "1" : "0");
                line.append(" enabled=").append(node.isEnabled() ? "1" : "0");
                line.append(" focused=").append(node.isFocused() ? "1" : "0");
                String viewId = "";
                try { String rawId = node.getViewIdResourceName(); if (rawId != null) viewId = rawId; } catch (Exception ignored) { }
                line.append(" id=\"").append(escField(viewId)).append("\"");
                line.append(" bounds=").append(r.left).append(",").append(r.top).append(",").append(r.right).append(",").append(r.bottom);
                lines.add(line.toString());
                count[0]++;
            } else if (!editable) {
                // EXEMPTION REMOVED (J-E, closure-2): even a
                // non-interesting non-editable node is classified
                // before its text may become lastText — no node is
                // waved through as a pairing source unclassified.
                String lbT2 = "";
                try { lbT2 = labeledByTextOf(node); } catch (Exception ignored) { }
                reservedForLastText = reservedKind(node, null, lbT2, lastText[0]);
            }
            // IDENTITY HYGIENE (J3) + J-E + KIND-CARRY (closure-3):
            // lastText updates ONLY from a non-editable node's text,
            // and never from a reserved-classified node's text —
            // reservedKind has now run for EVERY non-editable node
            // above (interesting or not) before this update.
            // Ordinary labels still pair: reservedKind returning
            // null is the ordinary verdict, and their text still
            // pairs following fields. Wherever lastText updates,
            // lastKind updates too: it takes this node's own verdict
            // (null when ordinary), so the NEXT field inherits the
            // KIND even when the text itself was blocked. DIGIT
            // GUARD (closure-3): text with a run of 4+ digits never
            // becomes lastText; the kind still carries.
            if (!editable && !ownText.isEmpty()) {
                lastKind[0] = reservedForLastText;
                if (reservedForLastText == null && !hasDigitRun4(ownText)) lastText[0] = ownText;
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                collectStructured(node.getChild(i), lines, lastText, lastKind, count, depth + 1, truncated);
            }
        } catch (Exception e) { if (depth == 0) { traversalFailed = true; Log.w("NovaA11y", "structured traversal failed at root", e); } }
    }

    private static String escField(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", " ");
    }

    // ---------- Eyes: screenshot (API 30+) ----------
    public interface ScreenshotCallback {
        void onResult(boolean success, String base64Jpeg, String message);
    }

    public void screenshot(final ScreenshotCallback cb) {
        if (Build.VERSION.SDK_INT < 30) {
            cb.onResult(false, null, "BLOCKED: Screenshots through accessibility need Android 11 (API 30) or newer.");
            return;
        }
        try {
            Executor exec = getMainExecutor();
            takeScreenshot(Display.DEFAULT_DISPLAY, exec, new TakeScreenshotCallback() {
                @Override public void onSuccess(ScreenshotResult result) {
                    try {
                        Bitmap bmp = Bitmap.wrapHardwareBuffer(result.getHardwareBuffer(), result.getColorSpace());
                        if (bmp == null) { cb.onResult(false, null, "BLOCKED: Screenshot returned no image."); return; }
                        Bitmap copy = bmp.copy(Bitmap.Config.ARGB_8888, false);
                        ByteArrayOutputStream bos = new ByteArrayOutputStream();
                        copy.compress(Bitmap.CompressFormat.JPEG, 55, bos);
                        String b64 = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP);
                        try { result.getHardwareBuffer().close(); } catch (Exception ignored) {}
                        cb.onResult(true, b64, "OK: Screenshot taken.");
                    } catch (Exception e) {
                        cb.onResult(false, null, "BLOCKED: Screenshot failed: " + e.getMessage());
                    }
                }
                @Override public void onFailure(int errorCode) {
                    cb.onResult(false, null, "BLOCKED: Screenshot failed, error code " + errorCode + ".");
                }
            });
        } catch (Exception e) {
            cb.onResult(false, null, "BLOCKED: Screenshot failed: " + e.getMessage());
        }
    }

    // ---------- Eyes turned inward: her OWN window (self-view) ----------
    //
    // SELF-VIEW (self-view lane, 2026-11-23; owner order
    // 2026-11-23 07:39 EST): the structured read above reads the
    // ACTIVE window — his app of the moment, her hands' target.
    // This read aims the same machinery at HER OWN window: the
    // window whose root carries her own package, picked out of
    // getWindows() (the TYPE_APPLICATION window preferred, the
    // active/focused one first, else the largest). Where the
    // driving reads keep only "interesting" nodes, a look at
    // herself keeps EVERY visible node — a layout question is
    // about the whole face, not only its controls.
    //
    // The emitted shape is pinned to NovaSelfViewCore (the pure
    // parser/composer the fixture proves): a header naming the
    // window, then one NODE line per visible node with its
    // RENDERED bounds — what the screen actually drew, never
    // what the source intended. Text rides maskDigitRuns, the
    // shipped screen-read masking (J8), unchanged.
    //
    // Bounded at 300 nodes / ~12000 chars / depth 40 with the
    // honest TRUNCATED line, in the sibling reads' form — the
    // wider bound is deliberate: her own Settings pages are
    // long (the Permissions page's cards plus the manner card
    // below them), and the self-view executor reads control
    // state from the look IN CODE, so a look cut short above
    // the control would read as a control that is not there.
    // No exception escapes (the crash-path rule at
    // rootOrNull).
    public String readOwnWindowStructured() {
        try {
            String own = getPackageName();
            AccessibilityNodeInfo root = null;
            String title = "";
            try {
                java.util.List<AccessibilityWindowInfo> wins = getWindows();
                AccessibilityNodeInfo best = null;
                String bestTitle = "";
                int bestScore = -1;
                if (wins != null) {
                    for (AccessibilityWindowInfo w : wins) {
                        if (w == null) continue;
                        AccessibilityNodeInfo r = null;
                        try { r = w.getRoot(); } catch (Throwable ignored) { }
                        if (r == null) continue;
                        CharSequence pkg = null;
                        try { pkg = r.getPackageName(); } catch (Throwable ignored) { }
                        if (pkg == null || !own.equals(pkg.toString())) continue;
                        int score = 0;
                        try {
                            if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) score += 4;
                            if (w.isActive()) score += 2;
                            if (w.isFocused()) score += 1;
                            android.graphics.Rect wb = new android.graphics.Rect();
                            w.getBoundsInScreen(wb);
                            score += Math.min(3, (wb.width() * wb.height()) / 1000000);
                        } catch (Throwable ignored) { }
                        if (score > bestScore) {
                            bestScore = score;
                            best = r;
                            try {
                                CharSequence t = w.getTitle();
                                bestTitle = t == null ? "" : t.toString();
                            } catch (Throwable ignored) { bestTitle = ""; }
                        }
                    }
                }
                root = best;
                title = bestTitle;
            } catch (Throwable ignored) { }
            if (root == null) {
                // Fallback: the active window, when it is hers.
                AccessibilityNodeInfo active = rootOrNull();
                if (active != null) {
                    CharSequence pkg = null;
                    try { pkg = active.getPackageName(); } catch (Throwable ignored) { }
                    if (pkg != null && own.equals(pkg.toString())) root = active;
                }
            }
            if (root == null) {
                return "BLOCKED: My own window is not on screen right now — I am not the app in front, so there is no rendered face of mine to look at. Open me and ask again.";
            }
            android.graphics.Rect rb = new android.graphics.Rect();
            try { root.getBoundsInScreen(rb); } catch (Throwable ignored) { }
            List<String> lines = new ArrayList<String>();
            traversalFailed = false;
            int[] count = new int[]{0};
            boolean[] truncated = new boolean[]{false};
            collectSelfView(root, lines, count, 0, truncated);
            if (lines.isEmpty() && traversalFailed) return "BLOCKED: I tried to look at my own window but the scan itself failed — the window's contents could not be traversed. That is different from an empty screen; try again in a moment.";
            StringBuilder sb = new StringBuilder("OK: my own window — title=\"");
            sb.append(escField(title)).append("\" package=").append(own);
            sb.append(" size=").append(rb.width()).append("x").append(rb.height());
            sb.append(" nodes=").append(count[0]);
            boolean truncatedShown = false;
            for (String line : lines) {
                if (sb.length() + line.length() + 1 > 12000) { sb.append("\nTRUNCATED: my window has more than this look shows."); truncatedShown = true; break; }
                sb.append("\n").append(line);
            }
            if (truncated[0] && !truncatedShown) sb.append("\nTRUNCATED: my window has more than this look shows.");
            return sb.toString();
        } catch (Throwable t) {
            return "BLOCKED: Looking at my own window failed: " + t.getMessage();
        }
    }

    private void collectSelfView(AccessibilityNodeInfo node, List<String> lines, int[] count, int depth, boolean[] truncated) {
        if (node == null) return;
        if (depth > 40) { truncated[0] = true; return; }
        if (count[0] >= 300) { truncated[0] = true; return; }
        try {
            if (!node.isVisibleToUser()) return;
            String ownText = "";
            CharSequence t = node.getText();
            if (t != null) ownText = t.toString().trim();
            String ownDesc = "";
            CharSequence d = node.getContentDescription();
            if (d != null) ownDesc = d.toString().trim();
            android.graphics.Rect r = new android.graphics.Rect();
            node.getBoundsInScreen(r);
            String cls = "";
            CharSequence cn = node.getClassName();
            if (cn != null) { cls = cn.toString(); int dot = cls.lastIndexOf('.'); if (dot >= 0) cls = cls.substring(dot + 1); }
            StringBuilder line = new StringBuilder("NODE d=");
            line.append(depth);
            line.append(" class=").append(cls);
            line.append(" text=\"").append(escField(maskDigitRuns(ownText))).append("\"");
            line.append(" desc=\"").append(escField(maskDigitRuns(ownDesc))).append("\"");
            line.append(" bounds=").append(r.left).append(",").append(r.top).append(",").append(r.right).append(",").append(r.bottom);
            if (node.isClickable()) line.append(" clickable=1");
            if (node.isEditable()) line.append(" editable=1");
            if (node.isCheckable()) line.append(" checkable=1");
            if (node.isCheckable() && node.isChecked()) line.append(" checked=1");
            lines.add(line.toString());
            count[0]++;
            for (int i = 0; i < node.getChildCount(); i++) {
                collectSelfView(node.getChild(i), lines, count, depth + 1, truncated);
            }
        } catch (Exception e) { if (depth == 0) { traversalFailed = true; Log.w("NovaA11y", "self-view traversal failed at root", e); } }
    }
}
