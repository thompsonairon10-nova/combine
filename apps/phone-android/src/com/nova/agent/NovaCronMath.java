package com.nova.agent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.HashSet;
import java.util.Set;

/**
 * vc76 (SCHEDULER build): the pure schedule mathematics for Nova's
 * scheduled tasks. Android-free (org.json + java.util only) so the
 * fixture battery can drive it on the JVM, and so the native cron
 * receiver and the Kotlin cron core share ONE implementation of
 * "when does this job next run" — two implementations of that
 * question would eventually disagree, and a scheduler that
 * disagrees with itself lies about run times.
 *
 * Schedule JSON (stored on each job under "schedule"):
 *   {kind:"once",  fireAt:<ms>}
 *   {kind:"interval", everyMinutes:<int>, anchor:<ms of first fire>}
 *   {kind:"recur", recurrence:{freq:"DAILY"|"WEEKLY", interval:<int>,
 *        byDay:["MO",..] (WEEKLY only, optional)}, hh:<0-23>, mm:<0-59>,
 *        anchorDay:<ms, local midnight of the anchor day>}
 *   {kind:"cron",  expr:"<min hour dom month dow>"}
 *
 * The recurrence shape deliberately matches NovaNaturalTime's
 * shipped recurrence JSON (freq/interval/byDay codes) so a schedule
 * reads the same everywhere in the app.
 *
 * Cron semantics: standard five fields; lists, ranges and steps
 * are supported. Day-of-month / day-of-week follow the Vixie cron
 * rule: when BOTH are restricted, a day matches when EITHER does;
 * when only one is restricted, that one must match.
 */
public final class NovaCronMath {

    private NovaCronMath() { }

    private static final long MIN_MS = 60_000L;
    private static final long DAY_MS = 86_400_000L;

    /** Next run strictly after [afterMs], or 0 when there is none. */
    public static long nextRunAfter(JSONObject sched, long afterMs) {
        if (sched == null) return 0;
        try {
            String kind = sched.optString("kind", "");
            if ("once".equals(kind)) {
                long at = sched.optLong("fireAt", 0);
                return at > afterMs ? at : 0;
            }
            if ("interval".equals(kind)) {
                long step = Math.max(1, sched.optInt("everyMinutes", 0)) * MIN_MS;
                long anchor = sched.optLong("anchor", 0);
                if (step <= 0 || anchor <= 0) return 0;
                if (anchor > afterMs) return anchor;
                long k = (afterMs - anchor) / step + 1;
                return anchor + k * step;
            }
            if ("recur".equals(kind)) return nextRecur(sched, afterMs);
            if ("cron".equals(kind)) return nextCron(sched.optString("expr", ""), afterMs);
            return 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private static long nextRecur(JSONObject sched, long afterMs) throws Exception {
        JSONObject rec = sched.optJSONObject("recurrence");
        if (rec == null) return 0;
        String freq = rec.optString("freq", "");
        int interval = Math.max(1, rec.optInt("interval", 1));
        int hh = sched.optInt("hh", -1);
        int mm = sched.optInt("mm", 0);
        long anchorDay = sched.optLong("anchorDay", 0);
        if (hh < 0 || anchorDay <= 0) return 0;

        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(anchorDay);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long anchorMidnight = cal.getTimeInMillis();

        if ("DAILY".equals(freq)) {
            long t = anchorMidnight + hh * 3_600_000L + mm * MIN_MS;
            while (t <= afterMs) t += interval * DAY_MS;
            return t;
        }
        if ("WEEKLY".equals(freq)) {
            JSONArray byDay = rec.optJSONArray("byDay");
            Set<Integer> days = new HashSet<Integer>();
            if (byDay != null && byDay.length() > 0) {
                for (int i = 0; i < byDay.length(); i++) {
                    int d = calDayForCode(byDay.optString(i));
                    if (d > 0) days.add(d);
                }
            }
            if (days.isEmpty()) {
                cal.setTimeInMillis(anchorMidnight);
                days.add(cal.get(Calendar.DAY_OF_WEEK));
            }
            /* Walk day by day from the anchor week's Sunday; a day
               counts when its weekday is in the set AND its week
               index (whole weeks since the anchor week) is a
               multiple of the interval. Bounded at ~3 years. */
            cal.setTimeInMillis(anchorMidnight);
            int dow = cal.get(Calendar.DAY_OF_WEEK);
            long weekSunday = anchorMidnight - (dow - Calendar.SUNDAY) * DAY_MS;
            for (long day = weekSunday; day <= weekSunday + 3L * 366 * DAY_MS; day += DAY_MS) {
                cal.setTimeInMillis(day);
                if (!days.contains(cal.get(Calendar.DAY_OF_WEEK))) continue;
                long weekIndex = (day - weekSunday) / (7 * DAY_MS);
                if (weekIndex % interval != 0) continue;
                long t = day + hh * 3_600_000L + mm * MIN_MS;
                if (t > afterMs && t >= anchorMidnight) return t;
            }
            return 0;
        }
        return 0;
    }

    static int calDayForCode(String code) {
        if ("MO".equals(code)) return Calendar.MONDAY;
        if ("TU".equals(code)) return Calendar.TUESDAY;
        if ("WE".equals(code)) return Calendar.WEDNESDAY;
        if ("TH".equals(code)) return Calendar.THURSDAY;
        if ("FR".equals(code)) return Calendar.FRIDAY;
        if ("SA".equals(code)) return Calendar.SATURDAY;
        if ("SU".equals(code)) return Calendar.SUNDAY;
        return -1;
    }

    public static String codeForCalDay(int calDay) {
        switch (calDay) {
            case Calendar.MONDAY: return "MO";
            case Calendar.TUESDAY: return "TU";
            case Calendar.WEDNESDAY: return "WE";
            case Calendar.THURSDAY: return "TH";
            case Calendar.FRIDAY: return "FR";
            case Calendar.SATURDAY: return "SA";
            case Calendar.SUNDAY: return "SU";
            default: return "";
        }
    }

    // ---------- cron expressions ----------

    private static final class CronField {
        final Set<Integer> values = new HashSet<Integer>();
        boolean restricted; // false only for a bare "*"
    }

    private static CronField parseCronField(String field, int min, int max) {
        CronField out = new CronField();
        String f = field.trim();
        out.restricted = !"".equals(f) && !"*".equals(f) && !"*/1".equals(f);
        if ("".equals(f)) return out;
        for (String part : f.split(",")) {
            String p = part.trim();
            // Strict: any part that is not "*", a number, a
            // number range, or one of those with a /step makes
            // the whole field invalid (empty values). A lenient
            // read here once turned "a b c d e" into a valid
            // schedule — garbage must refuse, never arm.
            if (p.isEmpty()) { out.values.clear(); return out; }
            int step = 1;
            int slash = p.indexOf('/');
            if (slash >= 0) {
                Integer st = parseIntOrNull(p.substring(slash + 1));
                if (st == null || st < 1) { out.values.clear(); return out; }
                step = st;
                p = p.substring(0, slash);
            }
            int lo, hi;
            if ("*".equals(p)) { lo = min; hi = max; }
            else {
                int dash = p.indexOf('-');
                if (dash > 0) {
                    Integer a = parseIntOrNull(p.substring(0, dash));
                    Integer b = parseIntOrNull(p.substring(dash + 1));
                    if (a == null || b == null) { out.values.clear(); return out; }
                    lo = a; hi = b;
                } else {
                    Integer v = parseIntOrNull(p);
                    if (v == null) { out.values.clear(); return out; }
                    lo = hi = v;
                }
            }
            for (int v = lo; v <= hi; v += step) {
                if (v >= min && v <= max) out.values.add(v);
            }
        }
        return out;
    }

    private static Integer parseIntOrNull(String s) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return null; }
    }

    /** True when [expr] is a syntactically usable 5-field cron line. */
    public static boolean isValidCron(String expr) {
        if (expr == null) return false;
        String[] f = expr.trim().split("\\s+");
        if (f.length != 5) return false;
        try {
            return !parseCronField(f[0], 0, 59).values.isEmpty()
                && !parseCronField(f[1], 0, 23).values.isEmpty()
                && !parseCronField(f[2], 1, 31).values.isEmpty()
                && !parseCronField(f[3], 1, 12).values.isEmpty()
                && !parseCronField(f[4], 0, 7).values.isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    private static long nextCron(String expr, long afterMs) {
        if (!isValidCron(expr)) return 0;
        String[] f = expr.trim().split("\\s+");
        CronField minute = parseCronField(f[0], 0, 59);
        CronField hour = parseCronField(f[1], 0, 23);
        CronField dom = parseCronField(f[2], 1, 31);
        CronField month = parseCronField(f[3], 1, 12);
        CronField dow = parseCronField(f[4], 0, 7);
        if (dow.values.contains(0)) dow.values.add(7); // 0 and 7 are both Sunday
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(afterMs);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long t = cal.getTimeInMillis() + MIN_MS;
        long limit = t + 366L * DAY_MS;
        while (t <= limit) {
            cal.setTimeInMillis(t);
            if (month.values.contains(cal.get(Calendar.MONTH) + 1)
                && hour.values.contains(cal.get(Calendar.HOUR_OF_DAY))
                && minute.values.contains(cal.get(Calendar.MINUTE))) {
                boolean domHit = dom.values.contains(cal.get(Calendar.DAY_OF_MONTH));
                int calDow = cal.get(Calendar.DAY_OF_WEEK); // 1=Sun..7=Sat
                int cronDow = calDow - 1;                   // 0=Sun..6=Sat
                boolean dowHit = dow.values.contains(cronDow) || (cronDow == 0 && dow.values.contains(7));
                boolean dayOk;
                if (dom.restricted && dow.restricted) dayOk = domHit || dowHit;
                else if (dom.restricted) dayOk = domHit;
                else if (dow.restricted) dayOk = dowHit;
                else dayOk = true;
                if (dayOk) return t;
            }
            t += MIN_MS;
        }
        return 0;
    }

    /** Same wording as NovaNaturalTime.formatFireTime (display only). */
    public static String formatTime(long ms) {
        return new java.text.SimpleDateFormat("EEE, MMM d 'at' h:mm a", java.util.Locale.US)
            .format(new java.util.Date(ms));
    }

    /** One-line human description of a schedule JSON. */
    public static String describe(JSONObject sched) {
        if (sched == null) return "no schedule";
        try {
            String kind = sched.optString("kind", "");
            if ("once".equals(kind)) {
                return "once, at " + formatTime(sched.optLong("fireAt", 0));
            }
            if ("interval".equals(kind)) {
                int m = sched.optInt("everyMinutes", 0);
                if (m == 60) return "every hour";
                if (m % 60 == 0) return "every " + (m / 60) + " hours";
                return "every " + m + " minutes";
            }
            if ("cron".equals(kind)) {
                return "cron “" + sched.optString("expr", "") + "”";
            }
            if ("recur".equals(kind)) {
                JSONObject rec = sched.optJSONObject("recurrence");
                String base = rec == null ? "recurring" : NovaNaturalTime.INSTANCE.describeRecurrence(rec);
                int hh = sched.optInt("hh", 0);
                int mm = sched.optInt("mm", 0);
                int h12 = hh % 12 == 0 ? 12 : hh % 12;
                String ap = hh < 12 ? "am" : "pm";
                String clock = mm == 0 ? (h12 + ap) : (h12 + ":" + (mm < 10 ? "0" : "") + mm + ap);
                return base + " at " + clock;
            }
            return "recurring";
        } catch (Exception e) {
            return "recurring";
        }
    }
}
