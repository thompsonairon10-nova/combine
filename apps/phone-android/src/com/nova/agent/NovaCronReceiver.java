package com.nova.agent;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.BitmapFactory;
import android.os.Build;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.List;

/**
 * vc76 (SCHEDULER build): the native leg of Nova's scheduled
 * tasks. Alarms are registered per job through AlarmManager —
 * exact (setExactAndAllowWhileIdle) when the SCHEDULE_EXACT_ALARM
 * grant allows, inexact (setAndAllowWhileIdle) otherwise, and the
 * registration result is READ BACK and recorded on the job; a job
 * never claims an exactness it did not get.
 *
 * Two fire paths, one truth:
 *  - WARM (the store is loaded in this process): everything
 *    delegates to NovaCron.onAlarmFired, which is authoritative.
 *  - COLD (app closed; this receiver may be the whole process):
 *    the same decisions are made at file level against the
 *    on-device store — the account-sealed partition resolution
 *    mirrors NovaReminderReceiver's W-SEAL rule exactly (legacy
 *    file pre-accounts; the ACTIVE account's partition when the
 *    pointer names one; NOTHING fires when signed out). Guard
 *    evaluation is NovaCronGuard's, schedule mathematics is
 *    NovaCronMath's — the same code the warm path runs.
 *
 * On BOOT_COMPLETED, alarms are re-registered from the store
 * (Android clears them at reboot) and any run whose time passed
 * unrun is recorded MISSED — journalled, counted on the job, and
 * queued for her to report in chat. A missed run is never
 * silently re-run late and called on time.
 *
 * Honest limits (also in the fence): without the exact-alarm
 * grant, Doze can land a fire minutes late; Samsung's battery
 * killer can stop the process outright, in which case the fire
 * is late or missed and is REPORTED as such at the next boot /
 * app open — never back-dated, never faked. A foreground-service
 * start refused by Android 12+ background rules is recorded
 * "start-refused", not retried in secret.
 */
public class NovaCronReceiver extends BroadcastReceiver {
    public static final String ACTION_FIRE = "com.nova.agent.CRON_FIRE";
    public static final String EXTRA_ID = "cid";

    public static final int ARM_FAILED = 0;
    public static final int ARM_INEXACT = 1;
    public static final int ARM_EXACT = 2;

    private static int requestCode(String id) {
        int code = (id == null ? 0 : id.hashCode()) & 0x7fffffff;
        return code == 0 ? 7 : code;
    }

    public static PendingIntent pendingIntent(Context ctx, String id) {
        Intent i = new Intent(ctx, NovaCronReceiver.class);
        i.setAction(ACTION_FIRE);
        i.putExtra(EXTRA_ID, id == null ? "" : id);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(ctx, requestCode(id), i, flags);
    }

    /** Register (or replace) the alarm for one job. ARM_EXACT /
     *  ARM_INEXACT (registered, Doze may delay) / ARM_FAILED. */
    public static int scheduleJob(Context ctx, String id, long whenMillis) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return ARM_FAILED;
        PendingIntent pi = pendingIntent(ctx, id);
        try {
            if (Build.VERSION.SDK_INT >= 31 && am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenMillis, pi);
                return ARM_EXACT;
            }
            if (Build.VERSION.SDK_INT >= 23) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenMillis, pi);
            } else {
                am.set(AlarmManager.RTC_WAKEUP, whenMillis, pi);
            }
            return ARM_INEXACT;
        } catch (SecurityException se) {
            try {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenMillis, pi);
                return ARM_INEXACT;
            } catch (Exception e) {
                return ARM_FAILED;
            }
        } catch (Exception e) {
            return ARM_FAILED;
        }
    }

    /** Read-back: true only if the job's PendingIntent exists in
     *  the system registry (same discipline as reminders). */
    public static boolean isJobScheduled(Context ctx, String id) {
        try {
            Intent i = new Intent(ctx, NovaCronReceiver.class);
            i.setAction(ACTION_FIRE);
            int flags = PendingIntent.FLAG_NO_CREATE;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            return PendingIntent.getBroadcast(ctx, requestCode(id), i, flags) != null;
        } catch (Exception e) {
            return false;
        }
    }

    public static void cancelJob(Context ctx, String id) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = pendingIntent(ctx, id);
            am.cancel(pi);
            pi.cancel();
        } catch (Exception e) { Log.w("NovaCron", "cancel failed for job " + id, e); }
    }

    // ---------- alerts (hook ALERT + approval waits) ----------

    /** Pure (fixture-pinned): a scheduler alert posts only
     *  when he is NOT in the app (marker not fresh) AND the
     *  Settings notifications toggle is on. */
    static boolean alertShouldPost(boolean markerFresh, boolean notificationsOn) {
        return notificationsOn && !markerFresh;
    }

    /** Pure: the foreground-marker freshness test — the
     *  ReminderReceiver discipline, verbatim semantics
     *  (missing/future/stale all read as backgrounded: fail
     *  toward posting, never toward swallowing). */
    static boolean isForegroundMarkerFresh(long markerEpochMs, long nowMs) {
        return markerEpochMs > 0L && nowMs >= markerEpochMs
            && nowMs - markerEpochMs <= 60_000L;
    }

    private static long readForegroundMarkerMs(Context ctx) {
        try {
            File marker = new File(new File(ctx.getFilesDir(), "nova_store"), "app_foreground.txt");
            if (!marker.exists()) return 0L;
            FileInputStream in = new FileInputStream(marker);
            byte[] buf = new byte[(int) Math.min(marker.length(), 256)];
            int off = 0;
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n < 0) break;
                off += n;
            }
            in.close();
            String head = new String(buf, 0, off, "UTF-8").trim().split(" ")[0];
            return Long.parseLong(head);
        } catch (Exception e) {
            return 0L;
        }
    }

    /** The Settings notifications toggle from the resolved
     *  store file (default on; unreadable fails toward the
     *  shipped default). */
    private static boolean notificationsEnabled(Context ctx) {
        try {
            File f = resolveStoreFile(ctx);
            if (f == null) return true;
            JSONObject root = readStoreFile(f);
            if (root == null) return true;
            JSONObject s = root.optJSONObject("settings");
            return s == null || s.optBoolean("notifications", true);
        } catch (Exception e) {
            return true;
        }
    }

    /**
     * Post a scheduler alert on the reminders channel, under the
     * owner's notification-visibility rule: when he is in the app
     * (a chat is in the foreground in this process), no shade post
     * — the news lands in chat instead. In a cold process there is
     * no foreground chat, so the alert posts.
     *
     * vc88 relays fix (Change 4b): the in-process chat check
     * alone was the OLD same-chat gate — it posted while he was
     * in the app on any non-chat screen, and it ignored the
     * Settings toggle. The gate is now the full one: the
     * cross-process foreground marker (any screen, the
     * ReminderReceiver discipline) plus the toggle. A
     * suppression returns false exactly like the foreground
     * case — callers land the news in chat.
     */
    public static boolean postAlert(Context ctx, String title, String text, String id) {
        try {
            String fg = null;
            try { fg = NovaNotify.INSTANCE.getForegroundChatId(); } catch (Exception ignored) { }
            if (fg != null) return false;
            if (!alertShouldPost(
                    isForegroundMarkerFresh(readForegroundMarkerMs(ctx), System.currentTimeMillis()),
                    notificationsEnabled(ctx))) {
                return false;
            }
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return false;
            NovaNotifyPost.ensureRemindersChannel(nm);
            PendingIntent content = NovaNotifyPost.openApp(ctx, requestCode(id));
            Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
                    ? new Notification.Builder(ctx, "nova_reminders")
                    : new Notification.Builder(ctx);
            b.setContentTitle(title == null || title.length() == 0 ? "Nova" : title)
             .setContentText(text == null ? "" : text)
             .setSmallIcon(ctx.getResources().getIdentifier("ic_nova_notify", "drawable", ctx.getPackageName()))
             .setAutoCancel(true)
             .setContentIntent(content);
            nm.notify(requestCode(id), b.build());
            return true;
        } catch (Exception e) {
            Log.e("NovaCron", "alert post failed for " + id, e);
            return false;
        }
    }

    // ---------- account partition resolution (W-SEAL, mirrored) ----------

    private static boolean hasAccounts(Context ctx) {
        try {
            File accounts = new File(new File(ctx.getFilesDir(), "nova_store"), "accounts");
            String[] ids = accounts.list();
            return accounts.isDirectory() && ids != null && ids.length > 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static File resolveStoreFile(Context ctx) {
        File storeDir = new File(ctx.getFilesDir(), "nova_store");
        if (!hasAccounts(ctx)) {
            return new File(storeDir, "nova_state_v1.json");
        }
        try {
            File pointer = new File(storeDir, "active_account.txt");
            if (!pointer.exists()) return null;
            FileInputStream in = new FileInputStream(pointer);
            byte[] buf = new byte[(int) Math.min(pointer.length(), 256)];
            int off = 0;
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n < 0) break;
                off += n;
            }
            in.close();
            String id = new String(buf, 0, off, "UTF-8").trim();
            StringBuilder safe = new StringBuilder();
            for (int i = 0; i < id.length(); i++) {
                char c = id.charAt(i);
                if (Character.isLetterOrDigit(c) || c == '-' || c == '_') safe.append(c);
            }
            if (safe.length() == 0) return null;
            return new File(new File(new File(storeDir, "accounts"), safe.toString()), "nova_state_v1.json");
        } catch (Exception e) {
            return null;
        }
    }

    // ---------- store file helpers ----------

    private static JSONObject readStoreFile(File f) {
        try {
            if (f == null || !f.exists()) return null;
            FileInputStream in = new FileInputStream(f);
            byte[] buf = new byte[(int) f.length()];
            int off = 0;
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n < 0) break;
                off += n;
            }
            in.close();
            return new JSONObject(new String(buf, 0, off, "UTF-8"));
        } catch (Exception e) {
            return null;
        }
    }

    private static void writeStoreFile(File f, JSONObject root) {
        try {
            FileOutputStream out = new FileOutputStream(f);
            out.write(root.toString().getBytes("UTF-8"));
            out.close();
        } catch (Exception e) { Log.e("NovaCron", "store write failed", e); }
    }

    private static JSONObject findJob(JSONObject root, String id) {
        JSONArray jobs = root.optJSONArray(NovaCron.JOBS_KEY);
        if (jobs == null) return null;
        for (int i = 0; i < jobs.length(); i++) {
            JSONObject j = jobs.optJSONObject(i);
            if (j != null && id.equals(j.optString("id"))) return j;
        }
        return null;
    }

    /** Journal append at file level — same shape/cap as NovaJournal. */
    private static void appendJournal(JSONObject root, String kind, String stage, String text) {
        try {
            JSONArray arr = root.optJSONArray("journal");
            if (arr == null) { arr = new JSONArray(); root.put("journal", arr); }
            JSONObject e = new JSONObject();
            e.put("ts", System.currentTimeMillis());
            e.put("kind", kind);
            e.put("stage", stage);
            e.put("text", text);
            arr.put(e);
            while (arr.length() > 300) arr.remove(0);
        } catch (Exception ignored) { }
    }

    private static void appendNotice(JSONObject root, String key, String text) {
        try {
            JSONArray arr = root.optJSONArray(key);
            if (arr == null) { arr = new JSONArray(); root.put(key, arr); }
            arr.put(text);
        } catch (Exception ignored) { }
    }

    /** Fire lifecycle hooks at file level (cold process). */
    private void fireHooksFileLevel(Context ctx, JSONObject root, String event, String jobName, String detail) {
        JSONArray hooks = root.optJSONArray(NovaCron.HOOKS_KEY);
        List<JSONObject> firing = NovaCronGuard.hooksFor(hooks, event);
        for (JSONObject h : firing) {
            String action = h.optString("action");
            if ("LOG".equals(action)) {
                appendJournal(root, "hook", event, "Hook “" + h.optString("name") + "”: " + jobName + " — " + detail);
            } else if ("ALERT".equals(action)) {
                appendJournal(root, "hook", event, "Hook “" + h.optString("name") + "” alerted: " + jobName + " — " + detail);
                postAlert(ctx, "Nova — " + jobName, detail, "hook-" + h.optString("id"));
            }
        }
    }

    // ---------- receive ----------

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (intent == null) return;
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            if (NovaStore.INSTANCE.isLoaded()) {
                NovaCron.INSTANCE.reconcileOnOpen(ctx);
            } else {
                rescheduleFromStore(ctx);
            }
            // vc206 (Section A1): boot starts the work service body
            // too — ensureDaemon checks the seal itself, so a
            // signed-out boot starts nothing (A8).
            try { NovaWorkService.ensureDaemon(ctx); } catch (Exception ignored) { }
            return;
        }
        if (!ACTION_FIRE.equals(intent.getAction())) return;
        String jobId = intent.getStringExtra(EXTRA_ID);
        if (jobId == null || jobId.length() == 0) return;
        if (NovaStore.INSTANCE.isLoaded()) {
            NovaCron.INSTANCE.onAlarmFired(ctx, jobId);
            return;
        }
        fireCold(ctx, jobId);
    }

    /** Cold fire: the store is not loaded; decide at file level. */
    private void fireCold(Context ctx, String jobId) {
        File f = resolveStoreFile(ctx);
        if (f == null) return; // signed out — the job waits for its account
        JSONObject root = readStoreFile(f);
        if (root == null) return;
        JSONObject job = findJob(root, jobId);
        if (job == null || !job.optBoolean("enabled", true)) return;
        long now = System.currentTimeMillis();
        String name = job.optString("name");
        long dueAt = job.optLong("nextRunTs", 0);
        boolean heldRetry = job.optBoolean("heldRetry", false);
        if (dueAt > 0 && dueAt < now - NovaCron.GRACE_MS && !heldRetry) {
            appendJournal(root, "cron", "job-late", "Job “" + name + "” fired late (due " + NovaCronMath.formatTime(dueAt) + "): Android delivered the alarm after its time. The run proceeds and the lateness is on the record.");
        }
        JSONArray hooks = root.optJSONArray(NovaCron.HOOKS_KEY);
        NovaCronGuard.Decision g = NovaCronGuard.evaluate(hooks, now, false);
        if (g.kind == NovaCronGuard.STOP) {
            try { job.put("lastStatus", "stopped-by-hook"); } catch (Exception ignored) { }
            appendJournal(root, "cron", "job-stopped", "Job “" + name + "” was stopped by the hook “" + g.hookName + "” — it did not run.");
            appendNotice(root, NovaCron.PENDING_KEY, "⏸ “" + name + "” was stopped by your hook “" + g.hookName + "” and did not run.");
            long next = NovaCronMath.nextRunAfter(job.optJSONObject("schedule"), now);
            try { job.put("nextRunTs", next); } catch (Exception ignored) { }
            writeStoreFile(f, root);
            if (next > 0) scheduleJob(ctx, jobId, next);
            return;
        }
        if (g.kind == NovaCronGuard.HOLD_UNTIL) {
            try {
                job.put("lastStatus", "held");
                job.put("heldRetry", true);
                job.put("nextRunTs", g.untilMs);
            } catch (Exception ignored) { }
            appendJournal(root, "cron", "job-held", "Job “" + name + "” held by the hook “" + g.hookName + "” until " + NovaCronMath.formatTime(g.untilMs) + ".");
            appendNotice(root, NovaCron.PENDING_KEY, "⏸ “" + name + "” is held by your hook “" + g.hookName + "” — it runs at " + NovaCronMath.formatTime(g.untilMs) + " instead.");
            writeStoreFile(f, root);
            scheduleJob(ctx, jobId, g.untilMs);
            return;
        }
        if (g.kind == NovaCronGuard.NEED_APPROVAL) {
            try { job.put("lastStatus", "awaiting-approval"); } catch (Exception ignored) { }
            appendJournal(root, "cron", "job-awaiting-approval", "Job “" + name + "” is waiting for the owner's OK (hook “" + g.hookName + "”).");
            appendNotice(root, NovaCron.PENDING_KEY, "✋ “" + name + "” is due and waiting for your OK — say “approve " + name + "” and I run it.");
            writeStoreFile(f, root);
            postAlert(ctx, "Nova — " + name, "This job is due and waiting for your OK.", "approve-" + jobId);
            return;
        }
        // ALLOW: mark running, re-arm the next occurrence BEFORE
        // the handoff, fire job_started, hand off to the service.
        long next = NovaCronMath.nextRunAfter(job.optJSONObject("schedule"), now);
        try {
            job.put("heldRetry", false);
            job.put("lastRunTs", now);
            job.put("lastStatus", "running");
            job.put("nextRunTs", next);
        } catch (Exception ignored) { }
        fireHooksFileLevel(ctx, root, "job_started", name, "Started at " + NovaCronMath.formatTime(now) + ".");
        writeStoreFile(f, root);
        if (next > 0) scheduleJob(ctx, jobId, next);
        boolean handed = NovaWorkService.startCronJob(ctx, jobId);
        if (!handed) {
            JSONObject fresh = readStoreFile(f);
            if (fresh != null) {
                JSONObject fj = findJob(fresh, jobId);
                if (fj != null) {
                    try { fj.put("lastStatus", "start-refused"); } catch (Exception ignored) { }
                    appendJournal(fresh, "cron", "job-start-refused", "Job “" + name + "”: Android refused the background start; the run did not happen.");
                    appendNotice(fresh, NovaCron.PENDING_KEY, "⚠ “" + name + "” was due but Android refused to start Nova in the background, so it did not run. It stays on the record as start-refused, not run.");
                    fireHooksFileLevel(ctx, fresh, "job_failed", name, "Android refused the background start; the run did not happen.");
                    writeStoreFile(f, fresh);
                }
            }
        }
    }

    /** After a reboot: re-register alarms; record missed runs. */
    private void rescheduleFromStore(Context ctx) {
        try {
            File f = resolveStoreFile(ctx);
            if (f == null || !f.exists()) return;
            JSONObject root = readStoreFile(f);
            if (root == null) return;
            JSONArray jobs = root.optJSONArray(NovaCron.JOBS_KEY);
            if (jobs == null) return;
            long now = System.currentTimeMillis();
            boolean changed = false;
            for (int i = 0; i < jobs.length(); i++) {
                JSONObject job = jobs.optJSONObject(i);
                if (job == null) continue;
                if (!job.optBoolean("enabled", true)) continue;
                String id = job.optString("id");
                String name = job.optString("name");
                long nextRun = job.optLong("nextRunTs", 0);
                long lastRun = job.optLong("lastRunTs", 0);
                boolean heldRetry = job.optBoolean("heldRetry", false);
                if (heldRetry && nextRun > now) {
                    scheduleJob(ctx, id, nextRun);
                    continue;
                }
                if (nextRun > 0 && nextRun < now - NovaCron.GRACE_MS && lastRun < nextRun) {
                    // A run whose time passed unrun: MISSED, said plainly.
                    try {
                        job.put("missedCount", job.optInt("missedCount", 0) + 1);
                        job.put("lastStatus", "missed");
                        job.put("heldRetry", false);
                    } catch (Exception ignored) { }
                    appendNotice(root, NovaCron.MISSED_KEY, "⏰ Missed run: “" + name + "” was due " + NovaCronMath.formatTime(nextRun) + " and did not run (the phone was off, or Android stopped Nova). It was not run late in secret — this is the report.");
                    appendJournal(root, "cron", "job-missed", "Job “" + name + "” missed its " + NovaCronMath.formatTime(nextRun) + " run; reported, not faked.");
                    fireHooksFileLevel(ctx, root, "job_failed", name, "Missed its " + NovaCronMath.formatTime(nextRun) + " run — the phone was off or Android stopped Nova.");
                    changed = true;
                }
                long following = NovaCronMath.nextRunAfter(job.optJSONObject("schedule"), now);
                if (following <= 0) {
                    if (nextRun > 0 || heldRetry) {
                        try {
                            job.put("enabled", false);
                            job.put("nextRunTs", 0);
                        } catch (Exception ignored) { }
                        changed = true;
                    }
                    continue;
                }
                try { job.put("nextRunTs", following); } catch (Exception ignored) { }
                changed = true;
                scheduleJob(ctx, id, following);
            }
            if (changed) writeStoreFile(f, root);
        } catch (Exception e) { Log.e("NovaCron", "boot reschedule failed", e); }
    }
}
