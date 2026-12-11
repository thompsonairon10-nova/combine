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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * v11 (SCHED-01, on-device part): fires reminders scheduled from Nova's
 * chat / Goals while the app is closed. Alarms are registered by
 * NovaBridge.scheduleReminder() through AlarmManager; when one fires,
 * Android wakes this receiver and it posts the notification on the same
 * "nova_reminders" channel the bridge's notify() uses. On BOOT_COMPLETED
 * it re-registers any still-future reminders found in Nova's on-device
 * store, because Android clears all alarms at reboot.
 *
 * Honest limits: without the exact-alarm grant (Android 12+), alarms use
 * setAndAllowWhileIdle and can land a few minutes late under Doze; on
 * Samsung devices an aggressive battery mode can still delay them —
 * Nova's Settings says so ("keep Nova's battery Unrestricted").
 *
 * ACCOUNT RULE (W-SEAL, 2026-11-16): reminders are account data.
 * Each account's reminders live in its own store partition
 * (nova_store/accounts/<id>/nova_state_v1.json). This receiver is a
 * separate process and cannot read the encrypted account registry,
 * so the app records the ACTIVE (session) account in a plain
 * pointer file — nova_store/active_account.txt, an account id
 * only, no data, no secret — written on every signed-in entry and
 * deleted on sign-out (NovaReseal). Resolution:
 *  - No accounts exist yet (pre-account install): the legacy store
 *    path, exactly as before — the one implicit owner's reminders.
 *  - Pointer names an account: that account's partition is the
 *    store for rescheduling and status write-backs, and a fired
 *    alarm posts ONLY if its id is a reminder in that
 *    partition (an alarm registered under another account never
 *    posts into this account's session). (vc88 Change 6: the
 *    records this receiver reads and writes back are the
 *    reminders[] rows — the "tracked" array they used to ride
 *    is removed with the tasks layer.)
 *  - Accounts exist but no pointer (signed out): NOTHING fires,
 *    nothing is rescheduled, nothing is written back. The reminder
 *    waits for its account: its tracked status is untouched, and
 *    when that account signs in again the face re-registers it
 *    (future), advances it (recurring) or marks it missed
 *    (past-due one-shot) — it never leaks into another session.
 *
 * VC83 (ASSISTANT DUTIES, owner orders 2026-11-18):
 *  - Item 1 (notification visibility): a reminder that fires
 *    while he is IN the app posts nothing. The face records
 *    its foreground state in a plain marker file
 *    (nova_store/app_foreground.txt — the NovaForegroundMarker
 *    literals, keep in sync) at the same lifecycle moments it
 *    writes the account pointer; a fresh marker (<= 60 s,
 *    isForegroundMarkerFresh) suppresses the post and the
 *    fire is written back as status "delivered-in-app" — the
 *    face's drain (NovaChat.surfaceReminderFollowUps) tells
 *    him in the thread and lands the status on "fired".
 *    Missing/stale/future markers fail toward REMINDING.
 *  - Items 3+5: the shade body is composed from the tracked
 *    record (NovaReminderSource.fireBody — the reminder's
 *    text plus its ready words when they ride), and a
 *    successful post writes back status "fired" (one-shots)
 *    plus a "firedAt" stamp (all reminders), so a fired
 *    reminder is never again mistaken for a missed one and
 *    the chat follow-up can offer its words exactly once.
 */
public class NovaReminderReceiver extends BroadcastReceiver {
    public static final String ACTION_FIRE = "com.nova.agent.REMINDER_FIRE";
    public static final String EXTRA_ID = "rid";
    public static final String EXTRA_TITLE = "rtitle";
    public static final String EXTRA_TEXT = "rtext";

    private static int requestCode(String id) {
        /* Full positive int range (v11.1 fix round: widened from
           0x3fffffff to 0x7fffffff). Residual theory, stated honestly:
           two distinct ids whose String.hashCode() values collide
           still share a code and would clobber each other's alarms —
           the space is now the whole positive int range, so a
           collision needs a genuine hashCode collision, but it is
           not made impossible by this mask alone. */
        int code = (id == null ? 0 : id.hashCode()) & 0x7fffffff;
        return code == 0 ? 1 : code;
    }

    public static PendingIntent pendingIntent(Context ctx, String id, String title, String text) {
        Intent i = new Intent(ctx, NovaReminderReceiver.class);
        i.setAction(ACTION_FIRE);
        i.putExtra(EXTRA_ID, id == null ? "" : id);
        i.putExtra(EXTRA_TITLE, title == null ? "" : title);
        i.putExtra(EXTRA_TEXT, text == null ? "" : text);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(ctx, requestCode(id), i, flags);
    }

    /** Register (or replace) the alarm for one reminder. Returns false if AlarmManager refused. */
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

    /**
     * v11.1 read-back: after schedule(), the bridge confirms ONLY if the
     * reminder's PendingIntent actually exists in the system registry
     * (FLAG_NO_CREATE lookup — PendingIntent identity is action +
     * component + requestCode, extras excluded, so this matches the
     * intent schedule() registered). A bare "set() did not throw" was
     * v11's false-confirmation bug; this is the verification half.
     */
    public static boolean isScheduled(Context ctx, String id) {
        try {
            Intent i = new Intent(ctx, NovaReminderReceiver.class);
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
            /* v11.1: also cancel the PendingIntent itself, so the
               registration isScheduled() reads back is really gone
               after a cancel — AlarmManager.cancel alone leaves the
               intent registered, which would make the read-back lie. */
            pi.cancel();
        } catch (Exception e) { Log.w("NovaReminder", "cancel failed for reminder " + id, e); }
    }

    public static boolean exactAlarmsAllowed(Context ctx) {
        if (Build.VERSION.SDK_INT < 31) return true;
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            return am != null && am.canScheduleExactAlarms();
        } catch (Exception e) {
            return false;
        }
    }

    // ---------- v12 (leg 14 / organ 3): catch-up clock wakes ----------
    // A WAKE is not a reminder: it carries no user-facing text and
    // posts no notification of its own. It is the catch-up clock's
    // native leg — an AlarmManager alarm the page's scheduler sets so
    // Nova gets woken when the app is closed; when it fires, this
    // receiver nudges NovaWorkService IF the page has the work
    // service enabled (NovaWorkService.isEnabled), so queued work can
    // catch up. Wakes ride the SAME receiver as reminders (extend,
    // don't duplicate): PendingIntent identity includes the action,
    // so ACTION_WAKE registrations never collide with ACTION_FIRE
    // reminders even for the same id.
    //
    // Permission reality (targetSdk 35): Nova declares
    // SCHEDULE_EXACT_ALARM — the USER-grantable permission — and
    // deliberately NOT USE_EXACT_ALARM, which Android auto-grants
    // only to apps whose core function is an alarm clock or calendar;
    // Nova is neither and does not claim to be. Without the grant,
    // scheduleWake() falls back to setAndAllowWhileIdle and REPORTS
    // that it did so (WAKE_INEXACT) — it never claims an exact wake
    // it did not register.
    //
    // Honest limits: wakes are NOT re-registered on BOOT_COMPLETED —
    // the wake list lives in the page's store/journal, not natively,
    // so the page re-registers open wakes the next time the app opens
    // (the same pattern reminders' store write-back documents). And a
    // wake is a nudge, not a resurrection: if the maker has killed
    // Nova's process and Android refuses the foreground-service start
    // from this broadcast, the refusal is logged, never hidden.
    public static final String ACTION_WAKE = "com.nova.agent.WORK_WAKE";
    public static final String EXTRA_WAKE_LABEL = "wlabel";

    public static final int WAKE_FAILED = 0;
    public static final int WAKE_INEXACT = 1;
    public static final int WAKE_EXACT = 2;

    public static PendingIntent wakePendingIntent(Context ctx, String id, String label) {
        Intent i = new Intent(ctx, NovaReminderReceiver.class);
        i.setAction(ACTION_WAKE);
        i.putExtra(EXTRA_ID, id == null ? "" : id);
        i.putExtra(EXTRA_WAKE_LABEL, label == null ? "" : label);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(ctx, requestCode(id), i, flags);
    }

    /** Register (or replace) a catch-up wake. Returns WAKE_EXACT,
     *  WAKE_INEXACT (registered, but Android may delay it under Doze
     *  because the exact-alarm grant is absent) or WAKE_FAILED. */
    public static int scheduleWake(Context ctx, String id, long whenMillis, String label) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return WAKE_FAILED;
        PendingIntent pi = wakePendingIntent(ctx, id, label);
        try {
            if (Build.VERSION.SDK_INT >= 31 && am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenMillis, pi);
                return WAKE_EXACT;
            }
            if (Build.VERSION.SDK_INT >= 23) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenMillis, pi);
            } else {
                am.set(AlarmManager.RTC_WAKEUP, whenMillis, pi);
            }
            return WAKE_INEXACT;
        } catch (SecurityException se) {
            try {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenMillis, pi);
                return WAKE_INEXACT;
            } catch (Exception e) {
                return WAKE_FAILED;
            }
        } catch (Exception e) {
            return WAKE_FAILED;
        }
    }

    /** Read-back, same discipline as isScheduled(): true only if the
     *  wake's PendingIntent actually exists in the system registry. */
    public static boolean isWakeScheduled(Context ctx, String id) {
        try {
            Intent i = new Intent(ctx, NovaReminderReceiver.class);
            i.setAction(ACTION_WAKE);
            int flags = PendingIntent.FLAG_NO_CREATE;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            return PendingIntent.getBroadcast(ctx, requestCode(id), i, flags) != null;
        } catch (Exception e) {
            return false;
        }
    }

    public static void cancelWake(Context ctx, String id) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = wakePendingIntent(ctx, id, "");
            am.cancel(pi);
            pi.cancel();
        } catch (Exception e) { Log.w("NovaReminder", "cancelWake failed for wake " + id, e); }
    }

    /** The wake's whole job: if the page has the work service
     *  enabled, nudge it so queued work catches up. Package-private
     *  and static so the Robolectric suite can drive it directly.
     *  Returns true only if a start was handed to Android. */
    static boolean nudgeWorkService(Context ctx, String label) {
        if (!NovaWorkService.isEnabled(ctx)) return false;
        return NovaWorkService.start(ctx, (label == null || label.trim().isEmpty()) ? "Catch-up work" : label);
    }

    // ---------- account partition resolution (W-SEAL) ----------
    // The pointer literal mirrors NovaReseal.POINTER_DIR /
    // POINTER_FILE (nova_store/active_account.txt); keep in sync.

    /** True once any account partition exists on this phone. */
    private static boolean hasAccounts(Context ctx) {
        try {
            File accounts = new File(new File(ctx.getFilesDir(), "nova_store"), "accounts");
            String[] ids = accounts.list();
            return accounts.isDirectory() && ids != null && ids.length > 0;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * The store file this receiver may read/write right now:
     * the legacy file when no accounts exist; the ACTIVE
     * account's partition when the pointer names one; or null
     * when accounts exist but nobody is signed in — the
     * signed-out state in which this receiver does nothing.
     */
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
            /* Same sanitisation as NovaStore.accountFile: the
               id may name a directory only as [A-Za-z0-9_-]. */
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

    // ---------- vc83 item 1: the foreground marker ----------
    // The marker literal mirrors NovaForegroundMarker.DIR /
    // FILE (nova_store/app_foreground.txt); keep in sync.
    // Content: "<epochMillis> <screenName>", one line, no
    // data, no secret — the same shape as the account
    // pointer this receiver already reads.

    /** Pure: is a foreground marker timestamp proof he is
     *  in the app right now? Missing (<= 0), future-dated or
     *  older than the TTL all say no — fail toward posting,
     *  never toward swallowing. The TTL literal mirrors
     *  NovaNotify.FOREGROUND_MARKER_TTL_MS; keep in sync.
     *  NovaNotify.isAppForeground is the Kotlin twin; the
     *  two must agree on every input (NotifyFixture pins
     *  the agreement). */
    static boolean isForegroundMarkerFresh(long markerEpochMs, long nowMs) {
        return markerEpochMs > 0L && nowMs >= markerEpochMs
            && nowMs - markerEpochMs <= 60_000L;
    }

    /** vc88: the Settings notifications toggle, read from the
     *  store file this receiver already resolved (root →
     *  settings → notifications, default on — an unreadable
     *  store fails toward the shipped default, never toward
     *  swallowing a reminder silently). */
    private static boolean notificationsEnabled(File storeFile) {
        try {
            JSONObject root = readStoreFile(storeFile);
            if (root == null) return true;
            JSONObject s = root.optJSONObject("settings");
            return s == null || s.optBoolean("notifications", true);
        } catch (Exception e) {
            return true;
        }
    }

    /** Read the marker's epoch millis, or 0 when the marker
     *  is missing or unparseable (both read as backgrounded:
     *  the reminder posts). Capped read, the pointer's own
     *  discipline. */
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

    /** The tracked record for one reminder id from the store
     *  file, or null — the fire path composes its body and
     *  its write-backs from the record, never from stale
     *  extras alone. */
    private static JSONObject reminderRecordFor(File storeFile, String id) {
        if (id == null || id.length() == 0) return null;
        JSONObject root = readStoreFile(storeFile);
        if (root == null) return null;
        JSONArray tracked = root.optJSONArray("reminders");
        if (tracked == null) return null;
        for (int i = 0; i < tracked.length(); i++) {
            JSONObject o = tracked.optJSONObject(i);
            if (o == null) continue;
            if (id.equals(o.optString("id")) && "reminder".equals(o.optString("type"))) return o;
        }
        return null;
    }

    /** In account mode, a fired alarm belongs to the active
     *  account only if its id is a tracked reminder in that
     *  account's partition. Fails closed (false) on any read
     *  problem — an unprovable reminder never posts. */
    private static boolean reminderBelongsTo(File storeFile, String id) {
        if (id == null || id.length() == 0) return false;
        JSONObject root = readStoreFile(storeFile);
        if (root == null) return false;
        JSONArray tracked = root.optJSONArray("reminders");
        if (tracked == null) return false;
        for (int i = 0; i < tracked.length(); i++) {
            JSONObject o = tracked.optJSONObject(i);
            if (o == null) continue;
            if (id.equals(o.optString("id")) && "reminder".equals(o.optString("type"))) return true;
        }
        return false;
    }

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (intent == null) return;
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            rescheduleFromStore(ctx);
            return;
        }
        if (ACTION_WAKE.equals(intent.getAction())) {
            /* v12 catch-up clock: a wake posts nothing itself. It
               nudges the work service only when the page has it
               enabled; a refused start (background FGS restrictions,
               maker kill) is logged by NovaWorkService.start and is
               never reported anywhere as a successful catch-up. */
            nudgeWorkService(ctx, intent.getStringExtra(EXTRA_WAKE_LABEL));
            return;
        }
        String firedId = intent.getStringExtra(EXTRA_ID);
        /* W-SEAL account rule (see class doc): signed out —
           fire nothing of anyone's; in account mode, an alarm
           posts only for a reminder of the ACTIVE account's
           partition. A swallowed alarm changes no state: the
           reminder waits for its account's next sign-in. */
        File storeFile = resolveStoreFile(ctx);
        if (storeFile == null) return;
        if (hasAccounts(ctx) && !reminderBelongsTo(storeFile, firedId)) return;
        /* vc83 item 1: he is IN the app — post nothing. The
           fire is written back as "delivered-in-app"; the
           face's drain tells him in the thread and lands the
           status on "fired" (NovaChat.surfaceReminderFollowUps).
           The decision is logged either way — no silent drops. */
        long markerMs = readForegroundMarkerMs(ctx);
        long nowMs = System.currentTimeMillis();
        if (isForegroundMarkerFresh(markerMs, nowMs)) {
            Log.i("NovaReminder", "reminder " + firedId + " delivered in-app (foreground marker " + (nowMs - markerMs) + "ms old); no shade post");
            if (firedId != null) {
                try {
                    java.util.Map<String, String> ch = new java.util.HashMap<String, String>();
                    ch.put(firedId, "delivered-in-app");
                    writeBackStatuses(storeFile, ch);
                } catch (Exception e) { Log.e("NovaReminder", "delivered-in-app write-back failed for " + firedId, e); }
            }
            return;
        }
        /* vc88 relays fix (Change 4b): the Settings
           notifications toggle binds this path too — it was
           read only by NovaNotify.postTurnReply. With
           notifications off, the fire is written back exactly
           like an in-app delivery: the face still tells him
           in the thread, and the shade stays silent, as the
           Settings page promises ("Off — Nova posts no
           notifications"). */
        if (!notificationsEnabled(storeFile)) {
            Log.i("NovaReminder", "reminder " + firedId + " not posted: notifications are off in Settings; delivered in-app instead");
            if (firedId != null) {
                try {
                    java.util.Map<String, String> ch = new java.util.HashMap<String, String>();
                    ch.put(firedId, "delivered-in-app");
                    writeBackStatuses(storeFile, ch);
                } catch (Exception e) { Log.e("NovaReminder", "toggle delivered-in-app write-back failed for " + firedId, e); }
            }
            return;
        }
        /* vc83 items 3+5: the shade body is composed from the
           tracked record (its text + its ready words when they
           ride — NovaReminderSource.fireBody); the intent
           extras are the fallback when no record reads. */
        JSONObject record = reminderRecordFor(storeFile, firedId);
        String body = intent.getStringExtra(EXTRA_TEXT);
        if (record != null) {
            try {
                body = NovaReminderSource.INSTANCE.fireBody(record);
            } catch (Exception e) { Log.w("NovaReminder", "fire body composition failed for " + firedId, e); }
        }
        /* vc129 §7.3: a book reminder's post gains the
           sibling openBookCustomer extra (NovaNotify's pure
           parsing seam over the record's own source /
           sourceRef), so its tap lands on that customer's
           record. Any other reminder parses to null and its
           post is exactly as before. */
        String openBookCustomer = null;
        if (record != null) {
            try {
                openBookCustomer = NovaNotify.INSTANCE.openBookCustomerFor(
                    NovaReminderSource.INSTANCE.readSource(record),
                    NovaReminderSource.INSTANCE.readSourceRef(record));
            } catch (Exception e) { Log.w("NovaReminder", "book tap-landing parse failed for " + firedId, e); }
        }
        boolean posted = post(ctx, intent.getStringExtra(EXTRA_TITLE), body, firedId, openBookCustomer);
        if (posted && firedId != null) {
            /* vc83: a fired reminder is marked fired — the
               "fired" status for one-shots, a "firedAt" stamp
               for all — so it is never reclassified "missed"
               at face open, and the chat follow-up can offer
               its ready words exactly once. */
            try {
                writeBackFired(storeFile, firedId, System.currentTimeMillis());
            } catch (Exception e) { Log.e("NovaReminder", "fired write-back failed for " + firedId, e); }
        }
        if (!posted && firedId != null) {
            try {
                java.util.Map<String, String> ch = new java.util.HashMap<String, String>();
                ch.put(firedId, "notify-failed");
                writeBackStatuses(storeFile, ch);
            } catch (Exception e) { Log.e("NovaReminder", "notify-failed write-back failed for " + firedId, e); }
            // BUILD 95: a reminder whose notification never
            // posted records its hit on the reminders' own
            // blocker, through the program seam.
            try {
                NovaBlockerLog.INSTANCE.programHit(
                    "reminder-not-shown", "reminder · notify", "reminder " + firedId,
                    "show the reminder", "the notification did not post");
            } catch (Exception e) { Log.e("NovaReminder", "blocker hit failed for " + firedId, e); }
        }
    }

    static boolean post(Context ctx, String title, String text, String id) {
        return post(ctx, title, text, id, null);
    }

    static boolean post(Context ctx, String title, String text, String id, String openBookCustomer) {
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) { Log.e("NovaReminder", "No NotificationManager — reminder " + id + " could not be posted"); return false; }
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel("nova_reminders", "Nova reminders", NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription("Reminders and updates from Nova");
                nm.createNotificationChannel(ch);
            }
            Intent open = new Intent(Intent.ACTION_MAIN);
            open.setClassName(ctx.getPackageName(), "com.nova.agent.NovaMainActivity");
            open.addCategory(Intent.CATEGORY_LAUNCHER);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            /* vc129 §7.3: the book sibling extra, when the
               fired record named one (see onReceive). */
            if (openBookCustomer != null && openBookCustomer.length() > 0) {
                open.putExtra(NovaNotify.EXTRA_OPEN_BOOK_CUSTOMER, openBookCustomer);
            }
            int pflags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) pflags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent content = PendingIntent.getActivity(ctx, requestCode(id), open, pflags);
            Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
                    ? new Notification.Builder(ctx, "nova_reminders")
                    : new Notification.Builder(ctx);
            b.setContentTitle(title == null || title.length() == 0 ? "Nova reminder" : title)
             .setContentText(text == null ? "" : text)
             /* vc83: the expanded style carries the full
                composed body (a long reminder text — and its
                ready words — no longer truncate to one line
                in the shade). */
             .setStyle(new Notification.BigTextStyle().bigText(text == null ? "" : text))
             .setSmallIcon(ctx.getResources().getIdentifier("ic_nova_notify", "drawable", ctx.getPackageName()))
             .setAutoCancel(true)
             .setContentIntent(content);
            nm.notify(requestCode(id), b.build());
            return true;
        } catch (Exception e) {
            /* v11.1 fix round 4 (item 18): a failed notification post must
               not read as success — log it and report failure so the
               fired path records 'notify-failed' in the store. */
            Log.e("NovaReminder", "notify() failed for reminder " + id, e);
            return false;
        }
    }

    /**
     * After a reboot, re-register alarms for tracked reminders in the
     * store that are still in the future. Best-effort: any parse problem
     * simply leaves the alarms unset (Nova re-registers open reminders
     * from JS the next time the app opens).
     */
    private void rescheduleFromStore(Context ctx) {
        try {
            /* W-SEAL: re-register only the ACTIVE account's
               reminders (the pointer's partition); signed out,
               nothing is re-registered and nothing is marked —
               every account's reminders wait for their account. */
            File f = resolveStoreFile(ctx);
            if (f == null || !f.exists()) return;
            JSONObject root = readStoreFile(f);
            if (root == null) return;
            JSONArray tracked = root.optJSONArray("reminders");
            if (tracked == null) return;
            long now = System.currentTimeMillis();
            Map<String, String> changes = new LinkedHashMap<String, String>();
            for (int i = 0; i < tracked.length(); i++) {
                JSONObject o = tracked.optJSONObject(i);
                if (o == null) continue;
                if (!"reminder".equals(o.optString("type"))) continue;
                String status = o.optString("status");
                /* v11.1 fix round 3: terminal states are never
                   resurrected — cancelled/done/fired, and now also
                   failed/missed, are all skipped. vc83: a
                   "delivered-in-app" reminder (fired while he was
                   in the app, awaiting the face's drain) is also
                   skipped — re-registering its past fireAt here
                   would rewrite it "missed" before the drain can
                   land it on "fired". */
                if ("cancelled".equals(status) || "done".equals(status) || "fired".equals(status)
                        || "failed".equals(status) || "missed".equals(status)
                        || "delivered-in-app".equals(status)) continue;
                long fireAt = o.optLong("fireAt", 0);
                /* v11.1 fix round 4: a past-due still-open reminder is
                   marked 'missed' in the write-back below — natively, in
                   this same pass — instead of being skipped silently and
                   only corrected the next time the app opens. */
                if (fireAt <= now) {
                    changes.put(o.optString("id"), "missed");
                    continue;
                }
                /* Honour schedule()'s result: a failed registration is
                   written back to the store as 'failed' below, so the
                   on-disk record never claims a reminder Android does
                   not actually hold. */
                boolean ok = schedule(ctx, o.optString("id"), fireAt, "Nova reminder", o.optString("text"));
                if (!ok) changes.put(o.optString("id"), "failed");
            }
            if (!changes.isEmpty()) writeBackStatuses(f, changes);
        } catch (Exception e) { Log.e("NovaReminder", "boot reschedule failed", e); }
    }

    private static JSONObject readStoreFile(File f) {
        try {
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

    /**
     * v11.1 fix round 4: the failure/missed write-back RE-READS the
     * store file immediately before writing and applies ONLY the
     * status changes to that fresh copy. The copy parsed at the top of
     * rescheduleFromStore may be stale by the time alarms have been
     * registered (the app itself can write the store in between);
     * writing the stale copy back would silently erase whatever
     * changed in between.
     */
    /**
     * vc83: the fired write-back — the same re-read-fresh
     * discipline as writeBackStatuses, extended past status:
     * every fired reminder gets a "firedAt" stamp; a ONE-SHOT
     * (no recurrence on the record) also lands on status
     * "fired". A recurring reminder keeps status "scheduled"
     * — the face's reschedule pass advances it to its next
     * occurrence, and the firedAt stamp is what lets its
     * follow-up offer once per occurrence.
     */
    static void writeBackFired(File f, String id, long firedAtMs) {
        try {
            JSONObject fresh = readStoreFile(f);
            if (fresh == null) return;
            JSONArray tracked = fresh.optJSONArray("reminders");
            if (tracked == null) return;
            boolean applied = false;
            for (int i = 0; i < tracked.length(); i++) {
                JSONObject o = tracked.optJSONObject(i);
                if (o == null) continue;
                if (!id.equals(o.optString("id")) || !"reminder".equals(o.optString("type"))) continue;
                o.put("firedAt", firedAtMs);
                if (!o.has("recurrence") || o.isNull("recurrence")) {
                    o.put("status", "fired");
                }
                applied = true;
            }
            if (!applied) return;
            FileOutputStream out = new FileOutputStream(f);
            out.write(fresh.toString().getBytes("UTF-8"));
            out.close();
        } catch (Exception e) { Log.e("NovaReminder", "fired write-back failed", e); }
    }

    static void writeBackStatuses(File f, Map<String, String> changes) {
        try {
            JSONObject fresh = readStoreFile(f);
            if (fresh == null) return;
            JSONArray tracked = fresh.optJSONArray("reminders");
            if (tracked == null) return;
            boolean applied = false;
            for (int i = 0; i < tracked.length(); i++) {
                JSONObject o = tracked.optJSONObject(i);
                if (o == null) continue;
                String target = changes.get(o.optString("id"));
                if (target != null && !target.equals(o.optString("status"))) {
                    try { o.put("status", target); applied = true; } catch (Exception e) { Log.w("NovaReminder", "status write failed for a tracked reminder", e); }
                }
            }
            if (!applied) return;
            FileOutputStream out = new FileOutputStream(f);
            out.write(fresh.toString().getBytes("UTF-8"));
            out.close();
        } catch (Exception e) { Log.e("NovaReminder", "status write-back failed", e); }
    }

}
