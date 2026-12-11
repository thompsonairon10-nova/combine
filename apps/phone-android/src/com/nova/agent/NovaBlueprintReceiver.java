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

/**
 * vc77: fires BLUEPRINTS — skills whose SKILL.md carries the
 * blueprint block (metadata.hermes.blueprint: schedule, deliver,
 * prompt, no_agent) and which the owner has ARMED on his word.
 * This receiver is NovaReminderReceiver's pattern copied, not
 * shared: its own action, its own PendingIntent namespace, its
 * own store keys ("blueprints" / "blueprintDue" in the same
 * per-account store file).
 *
 * What a fire does: it records the due run in the store
 * (blueprintDue[]), posts a notification on the nova_reminders
 * channel, advances the blueprint (lastRun, nextRun recomputed
 * by NovaSkillCore's schedule math) and registers the next
 * alarm. The skill's RUN itself happens when Nova is next awake:
 * the due list rides her system prompt and she runs the skill
 * and reports. Honest limits, same as reminders: without the
 * exact-alarm grant, alarms use setAndAllowWhileIdle and can
 * land minutes late under Doze; Samsung battery modes can delay
 * further. Nothing here claims an on-the-minute background run.
 *
 * ACCOUNT RULE (W-SEAL, same as the reminder receiver): the
 * store resolves through nova_store/active_account.txt; signed
 * out (accounts exist, no pointer) NOTHING fires and nothing is
 * written; in account mode a fired alarm acts only if its id is
 * an ARMED blueprint in the ACTIVE account's partition — fails
 * closed on any doubt.
 *
 * A blueprint is never armed by this receiver: arming happens
 * in NovaSkillShelf on the owner's word (with the v11.1
 * read-back discipline). BOOT_COMPLETED re-registers armed
 * blueprints from the store, surfacing one that came due while
 * the phone was off as a due entry instead of dropping it.
 */
public class NovaBlueprintReceiver extends BroadcastReceiver {
    public static final String ACTION_FIRE = "com.nova.agent.BLUEPRINT_FIRE";
    public static final String EXTRA_ID = "bid";
    public static final String EXTRA_TITLE = "btitle";
    public static final String EXTRA_TEXT = "btext";

    private static int requestCode(String id) {
        int code = ("bp:" + (id == null ? "" : id)).hashCode() & 0x7fffffff;
        return code == 0 ? 1 : code;
    }

    public static PendingIntent pendingIntent(Context ctx, String id, String title, String text) {
        Intent i = new Intent(ctx, NovaBlueprintReceiver.class);
        i.setAction(ACTION_FIRE);
        i.putExtra(EXTRA_ID, id == null ? "" : id);
        i.putExtra(EXTRA_TITLE, title == null ? "" : title);
        i.putExtra(EXTRA_TEXT, text == null ? "" : text);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(ctx, requestCode(id), i, flags);
    }

    /** Register (or replace) the alarm for one blueprint. Returns false if AlarmManager refused. */
    public static boolean schedule(Context ctx, String id, long whenMillis, String title, String text) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return false;
        PendingIntent pi = pendingIntent(ctx, id, title, text);
        try {
            if (Build.VERSION.SDK_INT >= 31 && am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenMillis, pi);
            } else if (Build.VERSION.SDK_INT >= 23) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenMillis, pi);
            } else {
                am.set(AlarmManager.RTC_WAKEUP, whenMillis, pi);
            }
            return true;
        } catch (SecurityException se) {
            try {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenMillis, pi);
                return true;
            } catch (Exception e) {
                return false;
            }
        } catch (Exception e) {
            return false;
        }
    }

    /** Read-back (v11.1 discipline): true only if the blueprint's
     *  PendingIntent actually exists in the system registry. */
    public static boolean isScheduled(Context ctx, String id) {
        try {
            Intent i = new Intent(ctx, NovaBlueprintReceiver.class);
            i.setAction(ACTION_FIRE);
            int flags = PendingIntent.FLAG_NO_CREATE;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            return PendingIntent.getBroadcast(ctx, requestCode(id), i, flags) != null;
        } catch (Exception e) {
            return false;
        }
    }

    public static void cancel(Context ctx, String id) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = pendingIntent(ctx, id, "", "");
            am.cancel(pi);
            pi.cancel();
        } catch (Exception e) { Log.w("NovaBlueprint", "cancel failed for blueprint " + id, e); }
    }

    // ---------- account partition resolution (W-SEAL) ----------
    // Copied from NovaReminderReceiver: the pointer literal mirrors
    // NovaReseal.POINTER_DIR / POINTER_FILE
    // (nova_store/active_account.txt); keep in sync.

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
        } catch (Exception e) { Log.e("NovaBlueprint", "store write-back failed", e); }
    }

    private static JSONObject findBlueprint(JSONObject root, String id) {
        JSONArray bps = root.optJSONArray("blueprints");
        if (bps == null) return null;
        for (int i = 0; i < bps.length(); i++) {
            JSONObject o = bps.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) return o;
        }
        return null;
    }

    /** Next fire for a blueprint record, or -1 when none. */
    private static long computeNext(JSONObject bp, long afterMillis) {
        try {
            NovaSkillCore.Schedule sched = NovaSkillCore.INSTANCE.parseSchedule(bp.optString("schedule"));
            if (sched == null) return -1;
            Long next = NovaSkillCore.INSTANCE.nextRun(sched, afterMillis, bp.optLong("anchor", afterMillis));
            return next == null ? -1 : next.longValue();
        } catch (Exception e) {
            return -1;
        }
    }

    private static void appendDue(JSONObject root, String id, long at, String schedule, boolean missed) {
        try {
            JSONArray due = root.optJSONArray("blueprintDue");
            if (due == null) {
                due = new JSONArray();
                root.put("blueprintDue", due);
            }
            JSONObject d = new JSONObject();
            d.put("id", id);
            d.put("at", at);
            d.put("schedule", schedule);
            if (missed) d.put("missed", true);
            due.put(d);
        } catch (Exception e) { Log.w("NovaBlueprint", "due append failed for " + id, e); }
    }

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (intent == null) return;
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            rescheduleFromStore(ctx);
            return;
        }
        if (!ACTION_FIRE.equals(intent.getAction())) return;
        String firedId = intent.getStringExtra(EXTRA_ID);
        if (firedId == null || firedId.length() == 0) return;
        File storeFile = resolveStoreFile(ctx);
        if (storeFile == null) return; // signed out: nothing fires
        JSONObject root = readStoreFile(storeFile);
        if (root == null) return;
        JSONObject bp = findBlueprint(root, firedId);
        /* Fail closed: an alarm acts only for an ARMED blueprint
           of the active account's partition. */
        if (bp == null || !"armed".equals(bp.optString("state"))) return;
        long now = System.currentTimeMillis();
        try {
            bp.put("lastRun", now);
            appendDue(root, firedId, now, bp.optString("schedule"), false);
            long next = computeNext(bp, now);
            if (next > now) {
                bp.put("nextRun", next);
                schedule(ctx, firedId, next,
                        intent.getStringExtra(EXTRA_TITLE), intent.getStringExtra(EXTRA_TEXT));
            } else {
                /* No next run (a one-shot that just fired): back to
                   a suggestion — re-arming is the owner's word. */
                bp.put("nextRun", 0);
                bp.put("state", "suggested");
            }
        } catch (Exception e) { Log.e("NovaBlueprint", "fire bookkeeping failed for " + firedId, e); }
        writeStoreFile(storeFile, root);
        post(ctx, intent.getStringExtra(EXTRA_TITLE), intent.getStringExtra(EXTRA_TEXT), firedId);
    }

    /** Pure (fixture-pinned): a blueprint alert posts only
     *  when he is NOT in the app (marker not fresh) AND the
     *  Settings notifications toggle is on — the same gate
     *  every other posting path takes. */
    static boolean alertShouldPost(boolean markerFresh, boolean notificationsOn) {
        return notificationsOn && !markerFresh;
    }

    /** Pure: the foreground-marker freshness test (the
     *  ReminderReceiver discipline, verbatim semantics). */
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

    static boolean post(Context ctx, String title, String text, String id) {
        try {
            // vc88 relays fix (Change 4b): this poster had NO
            // not-in-app gate at all — it posted over whatever
            // he was doing in the app, and ignored the
            // Settings toggle. The gate now matches the other
            // paths. A suppression loses nothing: the due
            // entry is already recorded (appendDue ran before
            // this call) and surfaces in chat when she is next
            // awake (NovaSkillShelf.dueText).
            if (!alertShouldPost(
                    isForegroundMarkerFresh(readForegroundMarkerMs(ctx), System.currentTimeMillis()),
                    notificationsEnabled(ctx))) {
                Log.i("NovaBlueprint", "blueprint " + id + " alert suppressed (in-app or notifications off); the due entry stands and surfaces in chat");
                return false;
            }
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) { Log.e("NovaBlueprint", "No NotificationManager — blueprint " + id + " could not be posted"); return false; }
            NovaNotifyPost.ensureRemindersChannel(nm);
            PendingIntent content = NovaNotifyPost.openApp(ctx, requestCode(id));
            Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
                    ? new Notification.Builder(ctx, "nova_reminders")
                    : new Notification.Builder(ctx);
            b.setContentTitle(title == null || title.length() == 0 ? "Nova blueprint: " + id : title)
             .setContentText(text == null ? "" : text)
             .setSmallIcon(ctx.getResources().getIdentifier("ic_nova_notify", "drawable", ctx.getPackageName()))
             .setAutoCancel(true)
             .setContentIntent(content);
            nm.notify(requestCode(id), b.build());
            return true;
        } catch (Exception e) {
            Log.e("NovaBlueprint", "notify() failed for blueprint " + id, e);
            return false;
        }
    }

    /** vc137 (fallback audit #14): the umbrella pass's
     *  blueprint leg — re-register the AlarmManager alarms
     *  of ARMED blueprints at a signed-in start, so an app
     *  upgrade (which, like a reboot, can leave armed
     *  blueprints with no live registration) is healed
     *  without waiting for the next boot. REGISTRATION
     *  ONLY: unlike the boot path below, this method never
     *  writes the store and never appends due entries —
     *  the app IS running, its store is loaded in memory,
     *  and a second store writer here could fight it.
     *  Missed-run bookkeeping (the due entries, the nextRun
     *  write-backs) stays with the boot path and the fire
     *  path, which own the store file when they run. An
     *  armed blueprint whose stored next run has passed is
     *  registered at its next computed occurrence, so the
     *  alarm exists again from this start on. */
    public static void reregisterAll(Context ctx) {
        try {
            File f = resolveStoreFile(ctx);
            if (f == null || !f.exists()) return;
            JSONObject root = readStoreFile(f);
            if (root == null) return;
            JSONArray bps = root.optJSONArray("blueprints");
            if (bps == null) return;
            long now = System.currentTimeMillis();
            for (int i = 0; i < bps.length(); i++) {
                JSONObject bp = bps.optJSONObject(i);
                if (bp == null) continue;
                if (!"armed".equals(bp.optString("state"))) continue;
                String id = bp.optString("id");
                long storedNext = bp.optLong("nextRun", 0);
                long when = storedNext > now ? storedNext : computeNext(bp, now);
                if (when > now) {
                    schedule(ctx, id, when, "Nova blueprint: " + id, "Time to run the '" + id + "' skill.");
                }
            }
        } catch (Exception e) { Log.e("NovaBlueprint", "umbrella re-register failed", e); }
    }

    /** After a reboot, re-register alarms for ARMED blueprints in
     *  the active account's store. A blueprint whose next run
     *  passed while the phone was off is surfaced as a missed due
     *  entry (never silently dropped) and advanced to its next
     *  occurrence. Fresh re-read discipline: this method reads
     *  once at the start and writes once at the end; the app is
     *  not running at BOOT, so no fresher copy can intervene. */
    private void rescheduleFromStore(Context ctx) {
        try {
            File f = resolveStoreFile(ctx);
            if (f == null || !f.exists()) return;
            JSONObject root = readStoreFile(f);
            if (root == null) return;
            JSONArray bps = root.optJSONArray("blueprints");
            if (bps == null) return;
            long now = System.currentTimeMillis();
            boolean changed = false;
            for (int i = 0; i < bps.length(); i++) {
                JSONObject bp = bps.optJSONObject(i);
                if (bp == null) continue;
                if (!"armed".equals(bp.optString("state"))) continue;
                String id = bp.optString("id");
                long storedNext = bp.optLong("nextRun", 0);
                if (storedNext > now) {
                    schedule(ctx, id, storedNext, "Nova blueprint: " + id, "Time to run the '" + id + "' skill.");
                    continue;
                }
                if (storedNext > 0) {
                    appendDue(root, id, storedNext, bp.optString("schedule"), true);
                    changed = true;
                }
                long next = computeNext(bp, now);
                if (next > now) {
                    bp.put("nextRun", next);
                    changed = true;
                    schedule(ctx, id, next, "Nova blueprint: " + id, "Time to run the '" + id + "' skill.");
                } else {
                    bp.put("nextRun", 0);
                    bp.put("state", "suggested");
                    changed = true;
                }
            }
            if (changed) writeStoreFile(f, root);
        } catch (Exception e) { Log.e("NovaBlueprint", "boot reschedule failed", e); }
    }
}
