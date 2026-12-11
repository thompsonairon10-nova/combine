package com.nova.agent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * vc76 (SCHEDULER build): the pure guard/hook evaluation for the
 * scheduler. Android-free (org.json + java.util) so there is ONE
 * implementation of "does a hook hold/stop this, and which hooks
 * fire on that event" — used by the Kotlin core when the store is
 * loaded in-process, and by NovaCronReceiver at file level when
 * the process is cold. Two implementations of a guardrail would
 * eventually disagree, and a guardrail that disagrees with itself
 * is not a guardrail.
 *
 * Guard law: a hook may only ADD a hold or a stop. Nothing here
 * can loosen NovaGate's approval modes — those are consulted by
 * the turn a job runs, untouched by this class.
 */
public final class NovaCronGuard {

    private NovaCronGuard() { }

    public static final int ALLOW = 0;
    public static final int HOLD_UNTIL = 1;
    public static final int NEED_APPROVAL = 2;
    public static final int STOP = 3;

    public static final class Decision {
        public int kind = ALLOW;
        public long untilMs = 0;
        public String hookName = "";
    }

    /** Is [nowMs] inside this quiet-hours hook's window? Windows
     *  wrap midnight (after 22, before 7). */
    public static boolean inWindow(JSONObject hook, long nowMs) {
        int after = hook.optInt("afterHour", -1);
        int before = hook.optInt("beforeHour", -1);
        if (after < 0 || before < 0) return false;
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(nowMs);
        int h = cal.get(Calendar.HOUR_OF_DAY);
        return after > before ? (h >= after || h < before) : (h >= after && h < before);
    }

    /** When the current window of [hook] ends (next beforeHour:00 after now). */
    public static long windowEnd(JSONObject hook, long nowMs) {
        int before = hook.optInt("beforeHour", 7);
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(nowMs);
        cal.set(Calendar.HOUR_OF_DAY, before);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= nowMs) cal.add(Calendar.DAY_OF_YEAR, 1);
        return cal.getTimeInMillis();
    }

    /**
     * The pre-action guard over a hooks array. GUARD_APPROVE
     * applies to runs only, never to deliveries (a finished job's
     * news is not held for approval) — [forDelivery] says which
     * is being decided.
     */
    public static Decision evaluate(JSONArray hooks, long nowMs, boolean forDelivery) {
        Decision d = new Decision();
        if (hooks == null) return d;
        // Precedence is by STRENGTH, not by list order: any STOP
        // in its window wins over every HOLD, and any HOLD wins
        // over an approval wait — so all hooks are scanned
        // before a HOLD or APPROVE verdict is returned.
        JSONObject holdHook = null;
        JSONObject approvalHook = null;
        for (int i = 0; i < hooks.length(); i++) {
            JSONObject h = hooks.optJSONObject(i);
            if (h == null) continue;
            if (!h.optBoolean("enabled", true)) continue;
            if (!"pre_action".equals(h.optString("event"))) continue;
            String action = h.optString("action");
            if ("GUARD_STOP".equals(action) && inWindow(h, nowMs)) {
                d.kind = STOP;
                d.hookName = h.optString("name");
                return d;
            }
            if ("GUARD_HOLD".equals(action) && inWindow(h, nowMs) && holdHook == null) holdHook = h;
            if ("GUARD_APPROVE".equals(action) && !forDelivery && approvalHook == null) approvalHook = h;
        }
        if (holdHook != null) {
            d.kind = HOLD_UNTIL;
            d.untilMs = windowEnd(holdHook, nowMs);
            d.hookName = holdHook.optString("name");
            return d;
        }
        if (approvalHook != null) {
            d.kind = NEED_APPROVAL;
            d.hookName = approvalHook.optString("name");
        }
        return d;
    }

    /** Enabled hooks that fire on [event] (job_failed also fires any_error hooks). */
    public static List<JSONObject> hooksFor(JSONArray hooks, String event) {
        List<JSONObject> out = new ArrayList<JSONObject>();
        if (hooks == null) return out;
        for (int i = 0; i < hooks.length(); i++) {
            JSONObject h = hooks.optJSONObject(i);
            if (h == null) continue;
            if (!h.optBoolean("enabled", true)) continue;
            String ev = h.optString("event");
            if (ev.equals(event) || ("job_failed".equals(event) && "any_error".equals(ev))) out.add(h);
        }
        return out;
    }
}
