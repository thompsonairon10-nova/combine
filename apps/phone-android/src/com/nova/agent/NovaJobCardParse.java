package com.nova.agent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * vc87 piece 12 (JOB CARDS): the pure layer of the job-card
 * piece — sibling to NovaCronParse, Android-free (org.json +
 * regex + java.util only) so the fixture battery drives it on
 * the JVM. It owns: which asks become cards and of what type
 * (classify), the pre-filled draft payload (prefill), the one
 * ordered field-set definition per type (fieldSet), schedule
 * composition from card state (composeSchedule — the WHEN
 * editor, the REPEAT chips and validation can never drift
 * because they all read this one function), task composition
 * (composeTask), draft validation (validateDraft), and the
 * guard-hook decision (decideGuardAction / hookSpec).
 *
 * Nothing here invents a scheduler capability: every schedule
 * produced is NovaCronMath's model, produced through
 * NovaCronParse's own arithmetic wherever that arithmetic
 * exists. The one branch extracted locally is the bare-clock
 * one-shot ("remind me at 6 …", "text my wife at 6pm …"):
 * NovaCronParse.parseOnce cannot read a bare clock with no
 * day word, so this file probes parseJobRequest with an
 * explicit " today" / " tomorrow" suffix — parseOnce's own
 * arithmetic, one implementation — and marks the field
 * defaulted when the day had to be rolled to tomorrow. A card
 * can SHOW that roll; a silent arm could not.
 *
 * COORDINATOR DECISION (vc87, 2026-11-18): §1.3 gate = OPTION
 * A — reminder cards are cron-backed (Set calls
 * NovaCron.createJob with task "Remind him: <what>"). This is
 * the named supersession of the vc76 out-of-scope line that
 * kept reminders on the vc74 leg.
 */
public final class NovaJobCardParse {

    private NovaJobCardParse() { }

    // ---------- shape lists (ONE copy, §2.2) ----------
    // Copied verbatim from NovaCronDoor's private predicates
    // (looksLikeJobCreate's workVerbs; looksLikeHook /
    // isJobListAsk's tests). The cron door's predicates stay
    // private; this is the second and only other copy, and the
    // fixture pins the two doors' agreement on its shape
    // corpus. Do not fork a third copy anywhere.

    static final String[] WORK_VERBS = {
        "check", "read", "tell", "send", "summar", "look", "fetch",
        "get", "find", "post", "backup", "report", "scan", "monitor",
        "review", "write", "make"
    };

    static final String[] SEND_VERBS = { "send", "text", "message", "dm", "whatsapp" };

    public static final String IMPORTANT_DEFAULT = "Bills, deadlines, and anyone waiting on you";
    public static final String REPORTS_DEFAULT = "A short summary, here in chat";
    public static final String MISSED_VALUE = "Tell me when you're back";

    // ---------- small helpers ----------

    private static long localMidnight(long ms) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(ms);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    private static boolean anyContains(String hay, String[] needles) {
        for (String n : needles) if (hay.contains(n)) return true;
        return false;
    }

    private static boolean hasWorkVerb(String lower) {
        return anyContains(lower, WORK_VERBS);
    }

    private static boolean reminderShaped(String lower) {
        return lower.startsWith("remind me") || lower.startsWith("set a reminder")
            || lower.startsWith("reminder:");
    }

    /** Mirror of NovaCronDoor.looksLikeHook (same tests, same order). */
    static boolean looksLikeHookShape(String t) {
        if (t.startsWith("if ") || t.startsWith("whenever ") || t.startsWith("when a job") ||
            t.startsWith("when any job") || t.startsWith("when an error")) return true;
        if (t.contains("never") && (t.contains("after") || t.contains("before")) &&
            (t.contains("hold") || t.contains("stop") || t.contains("run") || t.contains("send"))) return true;
        if (t.contains("tell me") && (t.contains("job fails") || t.contains("job finishes") ||
            t.contains("job starts") || t.contains("error"))) return true;
        if ((t.contains("ask me") || t.contains("check with me")) && t.contains("before")) return true;
        return false;
    }

    /** Mirror of NovaCronDoor.isJobListAsk. */
    static boolean isJobListShape(String t) {
        if (!t.contains("job") && !t.contains("scheduled") && !t.contains("schedule")) return false;
        return t.contains("what") || t.contains("list") || t.contains("show") ||
            t.contains("do you have") || t.contains("which") || t.contains("my jobs") ||
            t.contains("scheduled tasks") || t.equals("jobs");
    }

    /** Management shapes the cron door owns (its tryHandle order:
     *  approvals, hook list/delete, run-now, pause/resume/delete). */
    static boolean isManagementShape(String t) {
        if (t.startsWith("approve ") || t.startsWith("don't approve ") || t.startsWith("dont approve ") ||
            t.startsWith("reject ") || t.startsWith("run the job ")) return true;
        if (t.contains("hook") && (t.contains("what") || t.contains("list") || t.contains("show") ||
            t.contains("do you have"))) return true;
        if (t.startsWith("delete hook") || t.startsWith("remove hook")) return true;
        if (isJobListShape(t)) return true;
        if (t.startsWith("run ") && (t.contains(" now") || t.startsWith("run job"))) return true;
        if (t.startsWith("pause ") || (t.startsWith("stop ") && t.contains("job"))) return true;
        if (t.startsWith("resume ") || t.startsWith("unpause ") || t.startsWith("restart ")) return true;
        if (t.startsWith("delete ") || t.startsWith("remove ") || t.startsWith("cancel ")) return true;
        return false;
    }

    // ---------- the bare-clock probe (§3) ----------

    private static final Pattern DAY_WORD_P = Pattern.compile(
        "\\b(tomorrow|today|tonight|monday|tuesday|wednesday|thursday|friday|saturday|sunday|mon|tues|tue|wed|thurs|thur|thu|fri|sat|sun)\\b");
    private static final Pattern IN_N_P = Pattern.compile("\\bin\\s+\\d+\\s*(minutes?|hours?|days?)\\b");

    /**
     * parseJobRequest, plus the bare-clock fallback: when the
     * plain parse fails with "no schedule read" and a clock IS
     * readable but no day word was given, probe with an explicit
     * day word so parseOnce's own arithmetic composes the
     * one-shot — " today" first (a future time today stands),
     * then " tomorrow" (the roll, flagged via [rolledOut]).
     * An explicit today/tonight in his words is never rolled.
     */
    private static JSONObject parseWithFallback(String raw, long nowMs, boolean[] rolledOut) {
        JSONObject parsed = NovaCronParse.parseJobRequest(raw, nowMs);
        if (parsed.optBoolean("ok")) return parsed;
        if (!"no schedule read".equals(parsed.optString("reason"))) return parsed;
        String lower = raw.toLowerCase();
        if (NovaCronParse.findClock(lower) == null) return parsed;
        if (DAY_WORD_P.matcher(lower).find() || IN_N_P.matcher(lower).find()) return parsed;
        JSONObject today = NovaCronParse.parseJobRequest(raw + " today", nowMs);
        if (today.optBoolean("ok")) return today;
        if (lower.contains("today") || lower.contains("tonight")) return parsed;
        JSONObject tomorrow = NovaCronParse.parseJobRequest(raw + " tomorrow", nowMs);
        if (tomorrow.optBoolean("ok")) {
            if (rolledOut != null) rolledOut[0] = true;
            return tomorrow;
        }
        return parsed;
    }

    /** Can a reminder time be read at all (case §2.2f)? A clock,
     *  a daypart, an in-N, or a day word. */
    private static boolean canReadReminderTime(String lower) {
        if (NovaCronParse.findClock(lower) != null) return true;
        if (IN_N_P.matcher(lower).find()) return true;
        if (lower.contains("morning") || lower.contains("evening") || lower.contains("night") ||
            lower.contains("noon") || lower.contains("midnight")) return true;
        return DAY_WORD_P.matcher(lower).find();
    }

    // ---------- classify (§2.2) ----------

    /**
     * Mirror of NovaAnswerStraight.isQuestionLike (the turn
     * gate's question sort) — the second and only other copy,
     * in this file's shape-list discipline: the pure layer is
     * JVM-driven and cannot call the Kotlin sort, so the test
     * is mirrored here and JobCardSortFixture pins the mirror
     * on the defect corpus. The door (NovaJobCardDoor) ALSO
     * gates on the live NovaAnswerStraight.isQuestionLike.
     */
    static boolean isQuestionShaped(String raw) {
        String t = raw == null ? "" : raw.trim().toLowerCase();
        if (t.isEmpty()) return false;
        if (t.endsWith("?")) return true;
        String first = t.split("\\s+", 2)[0].replaceAll("^[,.!\"']+|[,.!\"']+$", "");
        switch (first) {
            case "what": case "how": case "why": case "when": case "where":
            case "who": case "whom": case "which": case "whose":
            case "is": case "are": case "was": case "were":
            case "can": case "could": case "does": case "do": case "did":
            case "should": case "would":
            case "explain": case "define": case "describe":
                return true;
            default:
                return false;
        }
    }

    /** Pasted text (a test, a document, a block) is not a chat
     *  order: more than one non-empty line is a paste. */
    static boolean isPastedText(String raw) {
        if (raw == null || !raw.contains("\n")) return false;
        int lines = 0;
        for (String ln : raw.split("\n")) if (!ln.trim().isEmpty()) lines++;
        return lines > 1;
    }

    /**
     * Decide whether [raw] becomes a card, and of what type.
     * Returns {card:true, type} or {card:false, reason}. Only
     * create-shaped asks this layer can fully parse are claimed;
     * hook and management shapes are the cron door's and never
     * reach the claim test.
     *
     * BUILD 65 §12 (the question→job-card sort fix; owner
     * defect report 2026-11-23 08:52 EST — a pasted test opened
     * a JOB-SETUP card with an invented date): a card opens
     * ONLY on an actual order carrying an actual date — a
     * schedule read from the ask's own words. A question is
     * answered, never carded; pasted text is not an order; and
     * no date is ever invented, rolled or defaulted into a
     * claim: an ask whose only schedule comes from the
     * tomorrow-roll or a daypart default opens no card and
     * falls through exactly as an unparseable ask does. (A
     * recurrence stated in words — "every day at 7" — carries
     * its schedule in the words; a recurring ask whose TIME is
     * a daypart default still shows that default flagged on
     * the card, the shipped §3 disclosure.)
     */
    public static JSONObject classify(String raw, long nowMs) {
        JSONObject out = new JSONObject();
        try {
            String text = raw == null ? "" : raw.trim();
            String t = text.toLowerCase();
            if (t.isEmpty()) { out.put("card", false); out.put("reason", "empty"); return out; }
            if (isPastedText(raw)) { out.put("card", false); out.put("reason", "pasted text is not an order"); return out; }
            if (looksLikeHookShape(t)) { out.put("card", false); out.put("reason", "hook shape — the cron door owns it"); return out; }
            if (isManagementShape(t)) { out.put("card", false); out.put("reason", "management shape — the cron door owns it"); return out; }
            if (isQuestionShaped(text)) { out.put("card", false); out.put("reason", "a question is answered, not carded — question shape"); return out; }

            boolean reminder = reminderShaped(t);
            boolean[] rolled = new boolean[1];
            JSONObject parsed = parseWithFallback(text, nowMs, rolled);
            if (rolled[0]) {
                // The bare-hour exception (§3's own reading, the
                // one prefill composes): a reminder whose bare
                // clock reads TODAY under the evening reading is
                // dated by its own words, not by the probe's
                // roll — the claim stands iff that composition
                // is itself neither defaulted nor rolled.
                JSONObject bareOnce = null;
                if (reminder && bareHourHit(t) != null && !DAY_WORD_P.matcher(t).find()
                    && NovaCronParse.parseRecurrence(t) == null) {
                    bareOnce = composeReminderOnce(text, nowMs);
                }
                if (bareOnce == null || bareOnce.optBoolean("defaulted")) {
                    out.put("card", false);
                    out.put("reason", "no date in the ask — the only reading rolls to a day the words never said");
                    return out;
                }
            }

            if (parsed.optBoolean("ok")) {
                JSONObject sched = parsed.optJSONObject("schedule");
                String kind = sched == null ? "" : sched.optString("kind");
                String taskLower = parsed.optString("task").toLowerCase();
                // A raw cron line lands on the generic card (§1.7).
                if ("cron".equals(kind)) { out.put("card", true); out.put("type", "generic"); return out; }
                // (a) a send that is HERS to perform → message. A
                // "remind me to text …" ask is a ping, not a send
                // (§2.3): the remind-me prefix keeps it a reminder.
                if (!reminder && hasSendTarget(taskLower)) { out.put("card", true); out.put("type", "message"); return out; }
                // (b) email work — work beats reminder (§2.3).
                if (taskLower.contains("email") || taskLower.contains("inbox") || taskLower.contains("mail") ||
                    t.contains("email") || t.contains("inbox")) {
                    out.put("card", true); out.put("type", "email-check"); return out;
                }
                boolean work = hasWorkVerb(t);
                // (c)+(d) a reminder-shaped ask with no work verb.
                if (reminder && !work) { out.put("card", true); out.put("type", "reminder"); return out; }
                // (e) any other parseable job.
                out.put("card", true); out.put("type", "generic"); return out;
            }

            // (f) unparseable by the job grammar, but a reminder
            // whose time this layer can read (bare clock / daypart).
            // §12: the claim stands only on a word-read clock whose
            // composed instant is neither a daypart default nor a
            // roll — a defaulted or rolled WHEN opens no card.
            if (reminder && canReadReminderTime(t)) {
                JSONObject once = composeReminderOnce(text, nowMs);
                if (once != null && !once.optBoolean("defaulted")
                    && NovaCronParse.findClock(t) != null) {
                    out.put("card", true); out.put("type", "reminder"); return out;
                }
                out.put("card", false);
                out.put("reason", "no date in the ask — a default or a roll is not a date");
                return out;
            }
            // (g) not ours — cron door / reminder route / model turn.
            out.put("card", false);
            out.put("reason", parsed.optString("reason", "no schedule read"));
            return out;
        } catch (Exception e) {
            try { out.put("card", false); out.put("reason", "classify failed: " + e.getMessage()); } catch (Exception ignored) { }
            return out;
        }
    }

    /** Send-verb + person target in the task clause (§2.2a). */
    static boolean hasSendTarget(String taskLower) {
        boolean verb = false;
        for (String v : SEND_VERBS) {
            if (Pattern.compile("\\b" + v + "\\b").matcher(taskLower).find()) { verb = true; break; }
        }
        if (!verb) return false;
        if (taskLower.contains(" to ")) return true;
        String[] possessive = { "my wife", "my husband", "my mum", "my mom", "my mother",
            "my father", "my sister", "my brother", "my boss", "my partner" };
        return anyContains(taskLower, possessive);
    }

    // ---------- field sets (§1) ----------

    private static JSONObject field(String key, String label, String kind) {
        JSONObject f = new JSONObject();
        try {
            f.put("key", key); f.put("label", label); f.put("kind", kind);
        } catch (Exception ignored) { }
        return f;
    }

    /**
     * The ONE ordered field-set definition per type — the
     * renderer iterates this, the fixture pins it. Kinds:
     * text (tap → edit sheet), when (tap → WHEN editor),
     * chips (tap a chip in place), toggle (tap flips in place).
     */
    public static JSONArray fieldSet(String type) {
        JSONArray a = new JSONArray();
        if ("email-check".equals(type)) {
            a.put(field("name", "NAME", "text"));
            a.put(field("does", "SHE DOES", "text"));
            a.put(field("when", "WHEN", "when"));
            a.put(field("important", "WHAT COUNTS AS IMPORTANT", "text"));
            a.put(field("reports", "REPORTS", "text"));
            a.put(field("guard", "GUARD", "toggle"));
        } else if ("reminder".equals(type)) {
            a.put(field("name", "NAME", "text"));
            a.put(field("what", "WHAT", "text"));
            a.put(field("when", "WHEN", "when"));
            a.put(field("repeat", "REPEAT", "chips"));
            a.put(field("missed", "IF I MISS IT", "chips"));
        } else if ("message".equals(type)) {
            a.put(field("name", "NAME", "text"));
            a.put(field("who", "WHO", "text"));
            a.put(field("message", "MESSAGE", "text"));
            a.put(field("when", "WHEN", "when"));
            a.put(field("guard", "GUARD", "toggle"));
        } else { // generic
            a.put(field("name", "NAME", "text"));
            a.put(field("does", "SHE DOES", "text"));
            a.put(field("when", "WHEN", "when"));
            a.put(field("reports", "REPORTS", "text"));
            a.put(field("guard", "GUARD", "toggle"));
        }
        return a;
    }

    // ---------- pre-fill (§3) ----------

    private static JSONObject fieldVal(String value, boolean defaulted) {
        JSONObject f = new JSONObject();
        try {
            f.put("value", value);
            f.put("edited", false);
            f.put("defaulted", defaulted);
        } catch (Exception ignored) { }
        return f;
    }

    /** The reminder's WHAT: the ask minus its reminder prefix
     *  and its schedule clauses (NovaCronParse's own cutting). */
    static String extractWhat(String raw, JSONObject parsed) {
        String base;
        if (parsed != null && parsed.optBoolean("ok")) {
            base = parsed.optString("task");
        } else {
            base = NovaCronParse.cleanTask(NovaCronParse.cutScheduleClauses(raw));
        }
        String w = base;
        w = w.replaceFirst("(?i)^remind me\\s+(to\\s+)?", "");
        w = w.replaceFirst("(?i)^set a reminder\\s+(for\\s+|to\\s+)?", "");
        w = w.replaceFirst("(?i)^reminder:\\s*", "");
        return NovaCronParse.cleanTask(w);
    }

    /** Was a name given explicitly (named "X" / call it X)? The
     *  parser's own patterns, re-applied to the raw ask. */
    private static boolean hasExplicitName(String raw) {
        return Pattern.compile("(?:named|called)\\s+\"[^\"]{1,60}\"").matcher(raw).find()
            || Pattern.compile("call it\\s+\"?[A-Za-z0-9]").matcher(raw).find();
    }

    /** The clock hit when [lower]'s first readable clock is a
     *  BARE hour — "at 6" with no minutes and no am/pm — else
     *  null. (findClock's span for the hit is what tells: the
     *  matched text is exactly "at H" / "@ H".) */
    private static NovaCronParse.ClockHit bareHourHit(String lower) {
        NovaCronParse.ClockHit c = NovaCronParse.findClock(lower);
        if (c == null) return null;
        String span = lower.substring(c.start, c.end).trim();
        return Pattern.compile("^(at|@)\\s*\\d{1,2}$").matcher(span).matches() ? c : null;
    }

    /**
     * Compose a reminder one-shot when parseJobRequest could
     * not — or should not — read it (the bare-clock branch of
     * §3). Daypart defaults are the parser's own table
     * (morning 08:00 / evening 18:00 / night 21:00 / 09:00).
     *
     * BARE-HOUR RULE (§3/§6B, the plan's named reading): a bare
     * hour ("at 6", no am/pm, no minutes) whose morning
     * reading is already past is read as the EVENING reading
     * the owner means — "remind me at 6 to call my wife" at
     * noon is today 18:00. A time still past after that rolls
     * to tomorrow and is flagged defaulted ("6" at 7pm means
     * tomorrow 6pm — said on the card, not assumed silently).
     * Clocks with am/pm or minutes keep findClock's 24-hour
     * reading untouched. Returns {schedule, defaulted} or null.
     */
    private static JSONObject composeReminderOnce(String raw, long nowMs) {
        try {
            String lower = raw.toLowerCase();
            NovaCronParse.ClockHit clock = NovaCronParse.findClock(lower);
            NovaCronParse.ClockHit bare = bareHourHit(lower);
            int hh, mm = 0;
            boolean defaulted = false;
            if (clock != null) {
                hh = clock.hh; mm = clock.mm;
                if (bare != null && hh >= 1 && hh <= 11) {
                    Calendar am = Calendar.getInstance();
                    am.setTimeInMillis(nowMs);
                    am.set(Calendar.HOUR_OF_DAY, hh);
                    am.set(Calendar.MINUTE, mm);
                    am.set(Calendar.SECOND, 0);
                    am.set(Calendar.MILLISECOND, 0);
                    if (am.getTimeInMillis() <= nowMs) hh += 12; // the evening reading
                }
            }
            else if (lower.contains("morning")) { hh = 8; defaulted = true; }
            else if (lower.contains("evening")) { hh = 18; defaulted = true; }
            else if (lower.contains("night")) { hh = 21; defaulted = true; }
            else { hh = 9; defaulted = true; }
            Calendar cal = Calendar.getInstance();
            cal.setTimeInMillis(nowMs);
            cal.set(Calendar.HOUR_OF_DAY, hh);
            cal.set(Calendar.MINUTE, mm);
            cal.set(Calendar.SECOND, 0);
            cal.set(Calendar.MILLISECOND, 0);
            if (lower.contains("tomorrow")) {
                cal.add(Calendar.DAY_OF_YEAR, 1);
            } else if (cal.getTimeInMillis() <= nowMs) {
                cal.add(Calendar.DAY_OF_YEAR, 1);
                defaulted = true; // the roll is said on the card (§3)
            }
            JSONObject out = new JSONObject();
            out.put("schedule", new JSONObject().put("kind", "once").put("fireAt", cal.getTimeInMillis()));
            out.put("defaulted", defaulted);
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    /** REPEAT's label, derived FROM the schedule (§1.2: two
     *  views of one schedule object). */
    public static String repeatLabel(JSONObject schedule) {
        if (schedule == null) return "Once";
        String kind = schedule.optString("kind");
        if ("recur".equals(kind)) {
            JSONObject rec = schedule.optJSONObject("recurrence");
            if (rec != null) {
                if ("DAILY".equals(rec.optString("freq"))) return "Every day";
                JSONArray byDay = rec.optJSONArray("byDay");
                if (byDay != null && byDay.length() == 5) {
                    String[] want = { "MO", "TU", "WE", "TH", "FR" };
                    boolean all = true;
                    for (String w : want) {
                        boolean seen = false;
                        for (int i = 0; i < byDay.length(); i++) if (w.equals(byDay.optString(i))) seen = true;
                        if (!seen) all = false;
                    }
                    if (all) return "Weekdays";
                }
                return "Every week";
            }
            return "Every day";
        }
        return "Once";
    }

    /** important-clause extraction (§3): the clause after an
     *  only / important / urgent / what-matters marker, or null
     *  when no usable clause exists. A "tell me what matters"
     *  tail belongs to this field, not to REPORTS (§6B pins the
     *  owner's ask to a defaulted REPORTS). */
    private static String extractImportant(String task) {
        String lower = task.toLowerCase();
        String[] markers = { "only ", "important", "urgent", "what matters" };
        for (String mk : markers) {
            int idx = lower.indexOf(mk);
            if (idx < 0) continue;
            String clause = task.substring(idx + mk.length()).trim();
            clause = clause.replaceFirst("(?i)^(is|are|:)\\s+", "");
            clause = clause.replaceFirst("(?i)^tell me about\\s+", "");
            clause = clause.replaceFirst("(?i)^tell me\\s+", "");
            clause = clause.replaceAll("[\\s,\\.]+$", "").trim();
            if (!clause.isEmpty()) {
                return Character.toUpperCase(clause.charAt(0)) + clause.substring(1);
            }
        }
        return null;
    }

    /** reports-clause extraction (§3): a report/summary marker's
     *  remainder, or null. The "tell me what matters" tail is
     *  the important field's, never this one's. */
    private static String extractReports(String task) {
        String lower = task.toLowerCase();
        if (lower.contains("what matters")) return null;
        String[] markers = { "report as", "summarise", "summarize", "report back" };
        for (String mk : markers) {
            int idx = lower.indexOf(mk);
            if (idx >= 0) {
                String clause = task.substring(idx, Math.min(task.length(), idx + mk.length() + 60)).trim();
                return clause.isEmpty() ? null : clause;
            }
        }
        return null;
    }

    /** who/message split for a message task (§3). */
    private static String[] extractWhoMessage(String task) {
        String rest = task.trim();
        rest = rest.replaceFirst("(?i)^(send|text|message|dm|whatsapp)\\s+", "");
        rest = rest.replaceFirst("(?i)^(a|an)\\s+(message|text|dm)\\s+", "");
        rest = rest.replaceFirst("(?i)^to\\s+", "");
        String who = rest, message = null;
        String[] seps = { ": ", " that ", " saying " };
        for (String sep : seps) {
            int idx = rest.toLowerCase().indexOf(sep);
            if (idx > 0) {
                who = rest.substring(0, idx).trim();
                message = rest.substring(idx + sep.length()).trim();
                break;
            }
        }
        if (message == null && (rest.toLowerCase().startsWith("my ") || rest.toLowerCase().startsWith("the "))) {
            // "my wife" style target with no separator: the
            // target is the first two words, the rest is the
            // message — when there is a rest.
            String[] words = rest.split("\\s+");
            if (words.length > 2) {
                who = words[0] + " " + words[1];
                StringBuilder sb = new StringBuilder();
                for (int i = 2; i < words.length; i++) { if (i > 2) sb.append(' '); sb.append(words[i]); }
                message = sb.toString().trim();
            }
        }
        if (message != null) {
            message = message.replaceAll("^[\"“]+", "").replaceAll("[\"”]+$", "").trim();
            if (message.isEmpty()) message = null;
        }
        return new String[] { who.trim(), message };
    }

    /**
     * The full draft payload for a carded ask (§3): {ok, type,
     * name, guard, schedule, scheduleText, fields, rawAsk} —
     * fields is an object keyed by the fieldSet keys, each
     * {value, edited:false, defaulted}. Drafts are created
     * UNARMED; nothing here touches the scheduler.
     */
    public static JSONObject prefill(String raw, long nowMs, boolean hasApproveHook) {
        JSONObject out = new JSONObject();
        try {
            JSONObject cls = classify(raw, nowMs);
            if (!cls.optBoolean("card")) {
                out.put("ok", false);
                out.put("reason", cls.optString("reason", "not a card ask"));
                return out;
            }
            String type = cls.optString("type");
            String text = raw.trim();
            String lower = text.toLowerCase();
            boolean[] rolled = new boolean[1];
            JSONObject parsed = parseWithFallback(text, nowMs, rolled);

            JSONObject schedule = null;
            String scheduleText = "";
            boolean whenDefaulted = false;
            // §3 bare-hour reminder branch: a bare hour with no
            // day word and no recurrence is composed HERE (the
            // evening-reading rule), not by the today/tomorrow
            // probes — the probes would keep findClock's
            // 24-hour reading and roll a noon "at 6" to
            // tomorrow 06:00, which is not what the words mean.
            if ("reminder".equals(type) && bareHourHit(lower) != null
                && !DAY_WORD_P.matcher(lower).find()
                && NovaCronParse.parseRecurrence(lower) == null) {
                JSONObject once = composeReminderOnce(text, nowMs);
                if (once != null) {
                    schedule = once.optJSONObject("schedule");
                    whenDefaulted = once.optBoolean("defaulted");
                    scheduleText = NovaCronMath.describe(schedule);
                }
            }
            if (schedule != null) {
                // composed above — fall through to field building
            } else if (parsed.optBoolean("ok")) {
                schedule = parsed.optJSONObject("schedule");
                scheduleText = parsed.optString("scheduleText");
                // Parser daypart defaults disclose themselves in
                // scheduleText ("(no time read — using …)").
                if (schedule != null && "recur".equals(schedule.optString("kind"))
                    && NovaCronParse.findClock(lower) == null) {
                    whenDefaulted = true;
                }
                if (rolled[0]) whenDefaulted = true;
            } else if ("reminder".equals(type)) {
                JSONObject once = composeReminderOnce(text, nowMs);
                if (once == null) {
                    out.put("ok", false);
                    out.put("reason", "no reminder time read");
                    return out;
                }
                schedule = once.optJSONObject("schedule");
                whenDefaulted = once.optBoolean("defaulted");
                scheduleText = NovaCronMath.describe(schedule);
            }
            if (schedule == null) {
                out.put("ok", false);
                out.put("reason", "no schedule read");
                return out;
            }
            if (scheduleText.isEmpty()) scheduleText = NovaCronMath.describe(schedule);

            JSONObject fields = new JSONObject();
            String name;
            String task = parsed.optBoolean("ok") ? parsed.optString("task") : "";

            if ("reminder".equals(type)) {
                String what = extractWhat(text, parsed);
                name = hasExplicitName(text) && parsed.optBoolean("ok")
                    ? parsed.optString("name") : NovaCronParse.deriveName(what);
                fields.put("name", fieldVal(name, false));
                fields.put("what", fieldVal(what, false));
                fields.put("when", fieldVal(NovaCronMath.describe(schedule), whenDefaulted));
                fields.put("repeat", fieldVal(repeatLabel(schedule), false));
                fields.put("missed", fieldVal(MISSED_VALUE, false));
            } else if ("message".equals(type)) {
                String[] wm = extractWhoMessage(task);
                name = parsed.optString("name");
                fields.put("name", fieldVal(name, false));
                fields.put("who", fieldVal(wm[0], false));
                if (wm[1] != null) fields.put("message", fieldVal(wm[1], false));
                else fields.put("message", fieldVal(wm[0], true)); // §3 fallback, flagged
                fields.put("when", fieldVal(NovaCronMath.describe(schedule), whenDefaulted));
                fields.put("guard", fieldVal(hasApproveHook ? "On" : "Off", false));
            } else {
                name = parsed.optString("name");
                fields.put("name", fieldVal(name, false));
                fields.put("does", fieldVal(task, false));
                fields.put("when", fieldVal(NovaCronMath.describe(schedule), whenDefaulted));
                if ("email-check".equals(type)) {
                    String imp = extractImportant(task);
                    if (imp != null) fields.put("important", fieldVal(imp, false));
                    else fields.put("important", fieldVal(IMPORTANT_DEFAULT, true));
                }
                String rep = extractReports(task);
                if (rep != null) fields.put("reports", fieldVal(rep, false));
                else fields.put("reports", fieldVal(REPORTS_DEFAULT, true));
                fields.put("guard", fieldVal(hasApproveHook ? "On" : "Off", false));
            }

            out.put("ok", true);
            out.put("type", type);
            out.put("name", name);
            out.put("guard", hasApproveHook);
            out.put("schedule", schedule);
            out.put("scheduleText", scheduleText);
            out.put("fields", fields);
            out.put("rawAsk", text);
            return out;
        } catch (Exception e) {
            try { out.put("ok", false); out.put("reason", "prefill failed: " + e.getMessage()); } catch (Exception ignored) { }
            return out;
        }
    }

    /**
     * Read a WHEN-editor time text ("7:30am", "at 7am", "19:30")
     * through NovaCronParse.findClock — the codebase's one
     * clock reader (§7: a time it cannot read is refused, never
     * guessed). Returns {ok, hh, mm} or {ok:false}.
     */
    public static JSONObject parseClockText(String text) {
        JSONObject out = new JSONObject();
        try {
            String s = text == null ? "" : text.trim().toLowerCase();
            NovaCronParse.ClockHit c = NovaCronParse.findClock(s);
            if (c == null && !s.startsWith("at")) c = NovaCronParse.findClock("at " + s);
            if (c == null) { out.put("ok", false); return out; }
            out.put("ok", true);
            out.put("hh", c.hh);
            out.put("mm", c.mm);
            return out;
        } catch (Exception e) {
            try { out.put("ok", false); } catch (Exception ignored) { }
            return out;
        }
    }

    // ---------- composeSchedule (§4.2) ----------

    /**
     * The ONE schedule-composition function: {ok, schedule} or
     * {ok:false, reason}. State: {kind: once|daily|weekdays|
     * weekly|interval|cron, hh, mm, dayOffset, weekday (Calendar
     * day), everyMinutes, expr, nowMs, anchorDay, intervalDays}.
     */
    public static JSONObject composeSchedule(JSONObject state) {
        JSONObject out = new JSONObject();
        try {
            String kind = state.optString("kind");
            long nowMs = state.optLong("nowMs", 0);
            int hh = state.optInt("hh", -1);
            int mm = state.optInt("mm", 0);
            if ("interval".equals(kind)) {
                int mins = state.optInt("everyMinutes", 0);
                if (mins < 1) { out.put("ok", false); out.put("reason", "an interval needs at least 1 minute"); return out; }
                JSONObject s = new JSONObject().put("kind", "interval")
                    .put("everyMinutes", mins).put("anchor", nowMs + mins * 60_000L);
                out.put("ok", true); out.put("schedule", s); return out;
            }
            if ("cron".equals(kind)) {
                String expr = state.optString("expr", "").trim();
                if (!NovaCronMath.isValidCron(expr)) {
                    out.put("ok", false);
                    out.put("reason", "that cron line does not parse: “" + expr + "”");
                    return out;
                }
                out.put("ok", true);
                out.put("schedule", new JSONObject().put("kind", "cron").put("expr", expr));
                return out;
            }
            if (hh < 0 || hh > 23 || mm < 0 || mm > 59) {
                out.put("ok", false); out.put("reason", "that time does not read"); return out;
            }
            long anchorDay = state.has("anchorDay") ? state.optLong("anchorDay") : localMidnight(nowMs);
            if ("once".equals(kind)) {
                Calendar cal = Calendar.getInstance();
                cal.setTimeInMillis(nowMs);
                cal.set(Calendar.HOUR_OF_DAY, hh);
                cal.set(Calendar.MINUTE, mm);
                cal.set(Calendar.SECOND, 0);
                cal.set(Calendar.MILLISECOND, 0);
                if (state.has("weekday")) {
                    int target = state.optInt("weekday");
                    int guard = 0;
                    while ((cal.get(Calendar.DAY_OF_WEEK) != target || cal.getTimeInMillis() <= nowMs) && guard++ < 8) {
                        cal.add(Calendar.DAY_OF_YEAR, 1);
                    }
                } else {
                    cal.add(Calendar.DAY_OF_YEAR, Math.max(0, state.optInt("dayOffset", 0)));
                }
                out.put("ok", true);
                out.put("schedule", new JSONObject().put("kind", "once").put("fireAt", cal.getTimeInMillis()));
                return out;
            }
            JSONObject rec = new JSONObject();
            if ("daily".equals(kind)) {
                rec.put("freq", "DAILY").put("interval", Math.max(1, state.optInt("intervalDays", 1)));
            } else if ("weekdays".equals(kind)) {
                rec.put("freq", "WEEKLY").put("interval", 1)
                    .put("byDay", new JSONArray().put("MO").put("TU").put("WE").put("TH").put("FR"));
            } else if ("weekly".equals(kind)) {
                rec.put("freq", "WEEKLY").put("interval", 1);
                JSONArray days = new JSONArray();
                if (state.has("weekday")) {
                    String code = NovaCronMath.codeForCalDay(state.optInt("weekday"));
                    if (!code.isEmpty()) days.put(code);
                }
                if (days.length() > 0) rec.put("byDay", days);
            } else {
                out.put("ok", false); out.put("reason", "unknown schedule kind: " + kind); return out;
            }
            JSONObject s = new JSONObject().put("kind", "recur").put("recurrence", rec)
                .put("hh", hh).put("mm", mm).put("anchorDay", anchorDay);
            out.put("ok", true); out.put("schedule", s); return out;
        } catch (Exception e) {
            try { out.put("ok", false); out.put("reason", "compose failed: " + e.getMessage()); } catch (Exception ignored) { }
            return out;
        }
    }

    // ---------- composeTask (§4.3) ----------

    private static JSONObject fieldOf(JSONObject draft, String key) {
        JSONObject fields = draft.optJSONObject("fields");
        return fields == null ? null : fields.optJSONObject(key);
    }

    private static String fval(JSONObject draft, String key) {
        JSONObject f = fieldOf(draft, key);
        return f == null ? "" : f.optString("value", "");
    }

    private static boolean fedited(JSONObject draft, String key) {
        JSONObject f = fieldOf(draft, key);
        return f != null && f.optBoolean("edited", false);
    }

    /**
     * The task the scheduler will run, composed from the draft.
     * An untouched email-check/generic card arms EXACTLY the
     * parser's task, byte-for-byte: the important/reports
     * clauses are appended only when their field was edited.
     */
    public static String composeTask(JSONObject draft) {
        String type = draft.optString("type");
        if ("reminder".equals(type)) {
            return "Remind him: " + fval(draft, "what");
        }
        if ("message".equals(type)) {
            return "Send a message to " + fval(draft, "who") + ": \"" + fval(draft, "message") + "\"";
        }
        StringBuilder sb = new StringBuilder(fval(draft, "does"));
        if ("email-check".equals(type) && fedited(draft, "important")) {
            sb.append(" What counts as important: ").append(fval(draft, "important")).append(".");
        }
        if (fedited(draft, "reports")) {
            sb.append(" Report as: ").append(fval(draft, "reports")).append(".");
        }
        return sb.toString();
    }

    // ---------- validation (§4.3) ----------

    /**
     * Validate a draft at field-Save and again at Set. Returns
     * the refusal reason, or null when the draft may arm.
     * Validation is the gate the Android layer calls BEFORE
     * NovaCron.createJob — a failed draft arms nothing.
     */
    public static String validateDraft(JSONObject draft, long nowMs) {
        if (draft == null) return "that card's draft is gone";
        String type = draft.optString("type");
        if (fval(draft, "name").trim().isEmpty() && draft.optString("name").trim().isEmpty()) {
            return "the job needs a name";
        }
        if ("reminder".equals(type)) {
            if (fval(draft, "what").trim().isEmpty()) return "the reminder needs its words";
        } else if ("message".equals(type)) {
            if (fval(draft, "who").trim().isEmpty()) return "the message needs who it's for";
            if (fval(draft, "message").trim().isEmpty()) return "the message needs its words";
        } else {
            if (fval(draft, "does").trim().isEmpty()) return "the job needs the work spelled out";
        }
        JSONObject sched = draft.optJSONObject("schedule");
        if (sched == null) return "no schedule read";
        String kind = sched.optString("kind");
        if ("once".equals(kind)) {
            if (sched.optLong("fireAt", 0) <= nowMs) return "That time is already past — pick a later one";
        } else if ("cron".equals(kind)) {
            if (!NovaCronMath.isValidCron(sched.optString("expr", ""))) return "that cron line does not parse";
        } else if ("interval".equals(kind)) {
            if (sched.optInt("everyMinutes", 0) < 1) return "an interval needs at least 1 minute";
        } else if ("recur".equals(kind)) {
            int hh = sched.optInt("hh", -1), mm = sched.optInt("mm", 0);
            if (hh < 0 || hh > 23 || mm < 0 || mm > 59) return "that time does not read";
        } else {
            return "no schedule read";
        }
        return null;
    }

    // ---------- guard (§1.5) ----------

    /** The GUARD_APPROVE hook a card creates at Set — the same
     *  shape NovaCronParse.parseHookRequest produces for the
     *  words path, so NovaCron.createHook reads it identically. */
    public static JSONObject hookSpec() {
        JSONObject h = new JSONObject();
        try {
            h.put("name", "Ask me before a job runs");
            h.put("event", "pre_action");
            h.put("action", "GUARD_APPROVE");
        } catch (Exception ignored) { }
        return h;
    }

    /**
     * The Set-time guard decision (§1.5): the toggle maps to
     * the GLOBAL pre_action/GUARD_APPROVE hook, create-only.
     * CREATE — toggle on, no enabled approve hook exists;
     * NONE_EXISTS — toggle on, one already exists (no
     * duplicates); NONE_OFF — toggle off (touch nothing: OFF
     * never deletes a hook he set in words).
     */
    public static String decideGuardAction(JSONArray existingHooks, boolean toggleOn) {
        if (!toggleOn) return "NONE_OFF";
        if (existingHooks != null) {
            for (int i = 0; i < existingHooks.length(); i++) {
                JSONObject h = existingHooks.optJSONObject(i);
                if (h == null) continue;
                if (!h.optBoolean("enabled", true)) continue;
                if ("pre_action".equals(h.optString("event")) && "GUARD_APPROVE".equals(h.optString("action"))) {
                    return "NONE_EXISTS";
                }
            }
        }
        return "CREATE";
    }

    /** True when an enabled pre_action/GUARD_APPROVE hook is in
     *  [hooks] (the prefill guard default, §3). */
    public static boolean hasApproveHook(JSONArray hooks) {
        return "NONE_EXISTS".equals(decideGuardAction(hooks, true));
    }

    // ---------- Change-in-words bypass (§4.6, pure core) ----------

    /** Would a create-shaped ask in [chatId] bypass the card
     *  door right now? True when a words-closed draft for the
     *  chat has not yet had its one bypass consumed. */
    public static boolean shouldBypass(JSONArray drafts, String chatId) {
        if (drafts == null) return false;
        for (int i = 0; i < drafts.length(); i++) {
            JSONObject d = drafts.optJSONObject(i);
            if (d == null) continue;
            if (chatId.equals(d.optString("chatId")) && "words".equals(d.optString("state"))
                && !d.optBoolean("bypassUsed", false)) return true;
        }
        return false;
    }

    /** Consume the one bypass: exactly one claim is suppressed,
     *  then none. Mutates the draft (bypassUsed) and returns
     *  whether a bypass was live. */
    public static boolean consumeWordsBypassPure(JSONArray drafts, String chatId) {
        if (drafts == null) return false;
        for (int i = 0; i < drafts.length(); i++) {
            JSONObject d = drafts.optJSONObject(i);
            if (d == null) continue;
            if (chatId.equals(d.optString("chatId")) && "words".equals(d.optString("state"))
                && !d.optBoolean("bypassUsed", false)) {
                try { d.put("bypassUsed", true); } catch (Exception ignored) { }
                return true;
            }
        }
        return false;
    }
}
