package com.nova.agent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * vc76 (SCHEDULER build): the deterministic natural-language layer
 * for scheduled tasks and hooks. Android-free (org.json + regex)
 * so the fixture battery drives it on the JVM. This is the plain-
 * words door: "every morning at 7, check my email and tell me what
 * matters" becomes a job; "if a job fails, tell me right away"
 * becomes a hook. Anything it cannot read, it refuses with a
 * reason — it never guesses a schedule into existence.
 *
 * Clock and recurrence reading mirror NovaNaturalTime's shipped
 * semantics (the same words mean the same times here as in
 * reminders); the schedule JSON produced is NovaCronMath's model.
 */
public final class NovaCronParse {

    private NovaCronParse() { }

    // ---------- clocks ----------

    static final class ClockHit {
        int hh, mm, start, end;
    }

    private static ClockHit clockFrom(String hStr, String mStr, String ap, int start, int end) {
        try {
            int hh = Integer.parseInt(hStr);
            int mm = (mStr == null || mStr.isEmpty()) ? 0 : Integer.parseInt(mStr);
            if (mm < 0 || mm > 59) return null;
            if (ap != null) {
                if (hh < 1 || hh > 12) return null;
                if ("pm".equals(ap) && hh < 12) hh += 12;
                if ("am".equals(ap) && hh == 12) hh = 0;
            } else if (hh < 0 || hh > 23) return null;
            ClockHit c = new ClockHit();
            c.hh = hh; c.mm = mm; c.start = start; c.end = end;
            return c;
        } catch (Exception e) {
            return null;
        }
    }

    /** First readable clock in [s] (lowercased copy is fine): noon /
     *  midnight, H:MM(am|pm), at H(am|pm), bare H:MM, at H. */
    public static ClockHit findClock(String s) {
        Matcher m;
        m = Pattern.compile("\\bnoon\\b").matcher(s);
        if (m.find()) { ClockHit c = new ClockHit(); c.hh = 12; c.mm = 0; c.start = m.start(); c.end = m.end(); return c; }
        m = Pattern.compile("\\bmidnight\\b").matcher(s);
        if (m.find()) { ClockHit c = new ClockHit(); c.hh = 0; c.mm = 0; c.start = m.start(); c.end = m.end(); return c; }
        m = Pattern.compile("\\b(\\d{1,2}):(\\d{2})\\s*(am|pm)\\b").matcher(s);
        if (m.find()) return clockFrom(m.group(1), m.group(2), m.group(3), m.start(), m.end());
        m = Pattern.compile("\\b(?:at|@)\\s*(\\d{1,2})\\s*(am|pm)\\b").matcher(s);
        if (m.find()) return clockFrom(m.group(1), null, m.group(2), m.start(), m.end());
        m = Pattern.compile("\\b(\\d{1,2}):(\\d{2})\\b").matcher(s);
        if (m.find()) return clockFrom(m.group(1), m.group(2), null, m.start(), m.end());
        m = Pattern.compile("\\b(?:at|@)\\s*(\\d{1,2})\\b").matcher(s);
        if (m.find()) return clockFrom(m.group(1), null, null, m.start(), m.end());
        return null;
    }

    private static final Pattern WEEKDAY_P = Pattern.compile(
        "\\b(monday|tuesday|wednesday|thursday|friday|saturday|sunday|mon|tues|tue|wed|thurs|thur|thu|fri|sat|sun)\\b");

    private static int calForWeekday(String w) {
        if (w.startsWith("mon")) return Calendar.MONDAY;
        if (w.startsWith("tue")) return Calendar.TUESDAY;
        if (w.startsWith("wed")) return Calendar.WEDNESDAY;
        if (w.startsWith("thu")) return Calendar.THURSDAY;
        if (w.startsWith("fri")) return Calendar.FRIDAY;
        if (w.startsWith("sat")) return Calendar.SATURDAY;
        if (w.startsWith("sun")) return Calendar.SUNDAY;
        return -1;
    }

    private static long localMidnight(long ms) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(ms);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    // ---------- job requests ----------

    /**
     * Read a job request. Returns {ok:true, name, task, scheduleText,
     * schedule} or {ok:false, reason}. [nowMs] anchors "today".
     */
    public static JSONObject parseJobRequest(String raw, long nowMs) {
        JSONObject out = new JSONObject();
        try {
            String text = raw == null ? "" : raw.trim();
            String lower = text.toLowerCase();
            if (text.isEmpty()) { out.put("ok", false); out.put("reason", "empty"); return out; }

            // Explicit name: named "X" / called "X" / call it X
            String name = null;
            Matcher nm = Pattern.compile("(?:named|called)\\s+\"([^\"]{1,60})\"").matcher(text);
            if (nm.find()) name = nm.group(1).trim();
            if (name == null) {
                nm = Pattern.compile("call it\\s+\"?([A-Za-z0-9][A-Za-z0-9 _\\-]{1,40})\"?(?=\\s*(,|:|$))").matcher(text);
                if (nm.find()) name = nm.group(1).trim();
            }

            JSONObject schedule = null;
            String scheduleText = null;
            String work = text; // schedule spans are cut out below

            // 1) explicit cron: "cron 0 7 * * * <task>"
            Matcher cm = Pattern.compile("^\\s*cron\\s+(\\S+)\\s+(\\S+)\\s+(\\S+)\\s+(\\S+)\\s+(\\S+)\\s*:?[\\s]+(.+)$",
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(text);
            if (cm.find()) {
                String expr = cm.group(1) + " " + cm.group(2) + " " + cm.group(3) + " " + cm.group(4) + " " + cm.group(5);
                if (!NovaCronMath.isValidCron(expr)) {
                    out.put("ok", false);
                    out.put("reason", "that cron line does not parse: “" + expr + "”");
                    return out;
                }
                schedule = new JSONObject().put("kind", "cron").put("expr", expr);
                scheduleText = "cron “" + expr + "”";
                work = cm.group(6);
            }

            // 2) interval: "every 30 minutes", "every 2 hours", "every hour", "hourly"
            if (schedule == null) {
                Matcher im = Pattern.compile("\\bevery\\s+(\\d+)?\\s*(minutes?|hours?)\\b").matcher(lower);
                if (im.find()) {
                    int n = im.group(1) == null ? 1 : Integer.parseInt(im.group(1));
                    int mins = im.group(2).startsWith("hour") ? n * 60 : n;
                    schedule = new JSONObject().put("kind", "interval")
                        .put("everyMinutes", mins).put("anchor", nowMs + mins * 60_000L);
                    scheduleText = NovaCronMath.describe(schedule);
                    work = cutSpan(text, im.start(), im.end());
                } else if (Pattern.compile("\\bhourly\\b").matcher(lower).find()) {
                    schedule = new JSONObject().put("kind", "interval")
                        .put("everyMinutes", 60).put("anchor", nowMs + 3_600_000L);
                    scheduleText = "every hour";
                    work = text.replaceAll("(?i)\\bhourly\\b", " ");
                }
            }

            // 3) recurrence + clock ("every day at 7", "every Monday at 9:30am", ...)
            if (schedule == null) {
                JSONObject rec = parseRecurrence(lower);
                if (rec != null) {
                    ClockHit clock = findClock(lower);
                    int hh, mm;
                    String defaultNote = null;
                    if (clock != null) { hh = clock.hh; mm = clock.mm; }
                    else if (lower.contains("morning")) { hh = 8; mm = 0; defaultNote = "8:00am"; }
                    else if (lower.contains("evening")) { hh = 18; mm = 0; defaultNote = "6:00pm"; }
                    else if (lower.contains("night")) { hh = 21; mm = 0; defaultNote = "9:00pm"; }
                    else { hh = 9; mm = 0; defaultNote = "9:00am"; }
                    schedule = new JSONObject().put("kind", "recur").put("recurrence", rec)
                        .put("hh", hh).put("mm", mm).put("anchorDay", localMidnight(nowMs));
                    scheduleText = NovaCronMath.describe(schedule)
                        + (clock == null ? " (no time read — using " + defaultNote + ")" : "");
                    work = cutScheduleClauses(text);
                }
            }

            // 4) one-shot: "tomorrow at 7", "in 20 minutes", "friday at 9"
            if (schedule == null) {
                JSONObject once = parseOnce(lower, nowMs);
                if (once != null) {
                    schedule = once;
                    scheduleText = NovaCronMath.describe(schedule);
                    work = cutScheduleClauses(text);
                }
            }

            if (schedule == null) {
                out.put("ok", false);
                out.put("reason", "no schedule read");
                return out;
            }

            String task = cleanTask(work);
            if (task.isEmpty()) {
                out.put("ok", false);
                out.put("reason", "no work read");
                return out;
            }
            if (name == null || name.isEmpty()) name = deriveName(task);
            out.put("ok", true);
            out.put("name", name);
            out.put("task", task);
            out.put("scheduleText", scheduleText);
            out.put("schedule", schedule);
            return out;
        } catch (Exception e) {
            try { out.put("ok", false); out.put("reason", "parse failed: " + e.getMessage()); } catch (Exception ignored) { }
            return out;
        }
    }

    /** Recurrence reading, mirroring NovaNaturalTime.parseRecurrence's
     *  covered phrases (subset shaped for job schedules). */
    static JSONObject parseRecurrence(String lower) throws Exception {
        String t = " " + lower + " ";
        if (Pattern.compile("\\bevery\\s+weekdays?\\b").matcher(t).find()
            || Pattern.compile("\\bweekdays\\s+at\\b").matcher(t).find()) {
            return new JSONObject().put("freq", "WEEKLY").put("interval", 1)
                .put("byDay", new JSONArray().put("MO").put("TU").put("WE").put("TH").put("FR"));
        }
        if (Pattern.compile("\\bevery\\s+weekend\\b").matcher(t).find()) {
            return new JSONObject().put("freq", "WEEKLY").put("interval", 1)
                .put("byDay", new JSONArray().put("SA").put("SU"));
        }
        Matcher m = Pattern.compile("\\bevery\\s+(\\d+)\\s+(day|week)s?\\b").matcher(t);
        if (m.find()) {
            return new JSONObject()
                .put("freq", "day".equals(m.group(2)) ? "DAILY" : "WEEKLY")
                .put("interval", Math.max(1, Integer.parseInt(m.group(1))));
        }
        int everyIdx = t.indexOf("every ");
        if (everyIdx >= 0) {
            String segment = t.substring(everyIdx, Math.min(t.length(), everyIdx + 48));
            JSONArray days = new JSONArray();
            Matcher wm = WEEKDAY_P.matcher(segment);
            while (wm.find()) {
                String code = NovaCronMath.codeForCalDay(calForWeekday(wm.group(1)));
                boolean seen = false;
                for (int i = 0; i < days.length(); i++) if (code.equals(days.optString(i))) seen = true;
                if (!code.isEmpty() && !seen) days.put(code);
            }
            if (days.length() > 0) {
                return new JSONObject().put("freq", "WEEKLY").put("interval", 1).put("byDay", days);
            }
        }
        if (Pattern.compile("\\bevery\\s+day\\b|\\bdaily\\b|\\bevery\\s+morning\\b|\\bevery\\s+evening\\b|\\bevery\\s+night\\b").matcher(t).find()) {
            return new JSONObject().put("freq", "DAILY").put("interval", 1);
        }
        if (Pattern.compile("\\bevery\\s+week\\b|\\bweekly\\b").matcher(t).find()) {
            return new JSONObject().put("freq", "WEEKLY").put("interval", 1);
        }
        return null;
    }

    private static JSONObject parseOnce(String lower, long nowMs) throws Exception {
        Matcher im = Pattern.compile("\\bin\\s+(\\d+)\\s*(minutes?|hours?|days?)\\b").matcher(lower);
        if (im.find()) {
            int n = Integer.parseInt(im.group(1));
            long unit = im.group(2).startsWith("day") ? 86_400_000L
                : im.group(2).startsWith("hour") ? 3_600_000L : 60_000L;
            return new JSONObject().put("kind", "once").put("fireAt", nowMs + n * unit);
        }
        ClockHit clock = findClock(lower);
        if (clock == null) return null;
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(nowMs);
        cal.set(Calendar.HOUR_OF_DAY, clock.hh);
        cal.set(Calendar.MINUTE, clock.mm);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (lower.contains("tomorrow")) {
            cal.add(Calendar.DAY_OF_YEAR, 1);
            return new JSONObject().put("kind", "once").put("fireAt", cal.getTimeInMillis());
        }
        if (lower.contains("today") || lower.contains("tonight")) {
            if (cal.getTimeInMillis() <= nowMs) return null;
            return new JSONObject().put("kind", "once").put("fireAt", cal.getTimeInMillis());
        }
        // A bare weekday ("friday at 9") as a one-shot: next such day.
        Matcher wm = WEEKDAY_P.matcher(lower);
        if (wm.find()) {
            int target = calForWeekday(wm.group(1));
            Calendar c2 = Calendar.getInstance();
            c2.setTimeInMillis(cal.getTimeInMillis());
            int guard = 0;
            while ((c2.get(Calendar.DAY_OF_WEEK) != target || c2.getTimeInMillis() <= nowMs) && guard++ < 8) {
                c2.add(Calendar.DAY_OF_YEAR, 1);
            }
            return new JSONObject().put("kind", "once").put("fireAt", c2.getTimeInMillis());
        }
        return null;
    }

    /** Remove the schedule-bearing clauses from a request, leaving the work. */
    static String cutScheduleClauses(String text) {
        String w = text;
        w = w.replaceAll("(?i)\\bevery\\s+\\d+\\s+(day|week)s?\\b", " ");
        w = w.replaceAll("(?i)\\bevery\\s+(weekdays?|weekend|day|week|morning|evening|night)\\b", " ");
        w = w.replaceAll("(?i)\\bevery\\s+(monday|tuesday|wednesday|thursday|friday|saturday|sunday|mon|tues|tue|wed|thurs|thur|thu|fri|sat|sun)(\\s*(,|and|&)\\s*(monday|tuesday|wednesday|thursday|friday|saturday|sunday|mon|tues|tue|wed|thurs|thur|thu|fri|sat|sun))*\\b", " ");
        w = w.replaceAll("(?i)\\b(daily|weekly|tomorrow|today|tonight)\\b", " ");
        w = w.replaceAll("(?i)\\bin\\s+\\d+\\s*(minutes?|hours?|days?)\\b", " ");
        w = w.replaceAll("(?i)\\b(?:at|@)\\s*\\d{1,2}(:\\d{2})?\\s*(am|pm)?\\b", " ");
        w = w.replaceAll("(?i)\\b\\d{1,2}:\\d{2}\\s*(am|pm)?\\b", " ");
        w = w.replaceAll("(?i)\\b(noon|midnight)\\b", " ");
        w = w.replaceAll("(?i)^\\s*(schedule|set up|create|add|make)\\s+(a\\s+)?(job|task)\\s+(to\\s+|that\\s+)?", " ");
        return w;
    }

    private static String cutSpan(String text, int startLower, int endLower) {
        // [lower] is a lowercased copy of [text] of equal length, so
        // spans translate directly.
        if (startLower < 0 || endLower > text.length() || startLower >= endLower) return text;
        return text.substring(0, startLower) + " " + text.substring(endLower);
    }

    static String cleanTask(String work) {
        String t = work == null ? "" : work;
        t = t.replaceAll("\\s+", " ").trim();
        t = t.replaceAll("^[\\s,:;\\-]+", "");
        t = t.replaceAll("(?i)^(and|then|to|please)\\s+", "");
        t = t.replaceAll("[\\s,]+$", "");
        return t.trim();
    }

    static String deriveName(String task) {
        String[] words = task.split("\\s+");
        StringBuilder sb = new StringBuilder();
        int n = Math.min(words.length, 5);
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(' ');
            sb.append(words[i]);
        }
        String name = sb.toString().replaceAll("[\"“”]", "").trim();
        if (name.length() > 0) name = Character.toUpperCase(name.charAt(0)) + name.substring(1);
        return name.length() > 44 ? name.substring(0, 44).trim() : name;
    }

    /** Longest case-insensitive name match in [text]; -1 when none. */
    public static int findJobIndex(String text, String[] names) {
        if (text == null || names == null) return -1;
        String lower = text.toLowerCase();
        int best = -1, bestLen = 0;
        for (int i = 0; i < names.length; i++) {
            String n = names[i] == null ? "" : names[i].toLowerCase();
            if (!n.isEmpty() && lower.contains(n) && n.length() > bestLen) {
                best = i; bestLen = n.length();
            }
        }
        return best;
    }

    // ---------- hook requests ----------

    /**
     * Read a hook request. Returns {ok:true, event, action, name,
     * afterHour?, beforeHour?} or {ok:false, reason}.
     * Events: job_started | job_finished | job_failed | any_error | pre_action.
     * Actions: LOG | ALERT | GUARD_HOLD | GUARD_APPROVE | GUARD_STOP.
     */
    public static JSONObject parseHookRequest(String raw) {
        JSONObject out = new JSONObject();
        try {
            String text = raw == null ? "" : raw.trim();
            String lower = text.toLowerCase();
            if (text.isEmpty()) { out.put("ok", false); out.put("reason", "empty"); return out; }

            // Quiet-hours window: "never send/run anything after 10pm (until 7am), hold it"
            boolean negation = Pattern.compile("\\b(never|don'?t|do not|no)\\b").matcher(lower).find();
            Matcher afterM = Pattern.compile("\\bafter\\s+(\\d{1,2})(:\\d{2})?\\s*(am|pm)?\\b").matcher(lower);
            if (negation && afterM.find() && Pattern.compile("\\b(send|run|anything|job|jobs|deliver)\\b").matcher(lower).find()) {
                ClockHit c = clockFrom(afterM.group(1), afterM.group(2) == null ? null : afterM.group(2).substring(1), afterM.group(3), 0, 0);
                int after = c == null ? 22 : c.hh;
                int before = 7;
                Matcher untilM = Pattern.compile("\\buntil\\s+(\\d{1,2})(:\\d{2})?\\s*(am|pm)?\\b").matcher(lower);
                if (untilM.find()) {
                    ClockHit u = clockFrom(untilM.group(1), untilM.group(2) == null ? null : untilM.group(2).substring(1), untilM.group(3), 0, 0);
                    if (u != null) before = u.hh;
                }
                boolean stop = Pattern.compile("\\b(stop|cancel|kill|drop)\\b").matcher(lower).find()
                    && !Pattern.compile("\\bhold\\b").matcher(lower).find();
                out.put("ok", true);
                out.put("event", "pre_action");
                out.put("action", stop ? "GUARD_STOP" : "GUARD_HOLD");
                out.put("afterHour", after);
                out.put("beforeHour", before);
                out.put("name", "Quiet hours " + hourLabel(after) + "–" + hourLabel(before) + (stop ? " (stop)" : " (hold)"));
                return out;
            }

            // Approval guard: "ask me before any job sends/runs ..."
            if (Pattern.compile("\\b(ask me|check with me|get my ok|my approval)\\b.*\\bbefore\\b").matcher(lower).find()
                || Pattern.compile("\\bbefore\\b.*\\b(ask me|check with me|get my ok)\\b").matcher(lower).find()) {
                out.put("ok", true);
                out.put("event", "pre_action");
                out.put("action", "GUARD_APPROVE");
                out.put("name", "Ask me before a job runs");
                return out;
            }

            // Lifecycle hooks.
            String event = null;
            if (Pattern.compile("\\bjob\\b.*\\b(fails?|failed|failure|errors?)\\b|\\b(fails?|failed)\\b.*\\bjob\\b").matcher(lower).find()) event = "job_failed";
            else if (Pattern.compile("\\bjob\\b.*\\b(finish|finishes|finished|complete|completes|completed|done)\\b").matcher(lower).find()) event = "job_finished";
            else if (Pattern.compile("\\bjob\\b.*\\b(start|starts|started|begins?)\\b").matcher(lower).find()) event = "job_started";
            else if (Pattern.compile("\\b(anything|something|an error|any error)\\b.*\\b(fail|fails|failed|error|wrong)\\b").matcher(lower).find()) event = "any_error";
            if (event == null) {
                out.put("ok", false);
                out.put("reason", "no event read");
                return out;
            }
            String action = null;
            if (Pattern.compile("\\b(tell me|alert me|let me know|notify me|message me)\\b").matcher(lower).find()) action = "ALERT";
            else if (Pattern.compile("\\b(just log|log it|log that|keep a log)\\b").matcher(lower).find()) action = "LOG";
            if (action == null) {
                out.put("ok", false);
                out.put("reason", "no action read");
                out.put("event", event);
                return out;
            }
            out.put("ok", true);
            out.put("event", event);
            out.put("action", action);
            out.put("name", hookName(event, action));
            return out;
        } catch (Exception e) {
            try { out.put("ok", false); out.put("reason", "parse failed: " + e.getMessage()); } catch (Exception ignored) { }
            return out;
        }
    }

    static String hourLabel(int hh) {
        int h12 = hh % 12 == 0 ? 12 : hh % 12;
        return h12 + (hh < 12 ? "am" : "pm");
    }

    static String hookName(String event, String action) {
        String ev = "job_failed".equals(event) ? "A job fails"
            : "job_finished".equals(event) ? "A job finishes"
            : "job_started".equals(event) ? "A job starts"
            : "Anything fails";
        return ev + ("ALERT".equals(action) ? " → tell me" : " → log it");
    }
}
