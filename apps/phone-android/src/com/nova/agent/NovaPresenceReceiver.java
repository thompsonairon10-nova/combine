package com.nova.agent;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

/**
 * PRESENCE lane (prepared 2026-11-22): the native leg of Nova's
 * quiet check-in — one single presence alarm, modelled on
 * NovaCronReceiver's arming discipline: exact
 * (setExactAndAllowWhileIdle) when the SCHEDULE_EXACT_ALARM
 * grant allows, inexact (setAndAllowWhileIdle) otherwise, and
 * the registration result is returned as the same ARM_EXACT /
 * ARM_INEXACT / ARM_FAILED codes. There is exactly one presence
 * PendingIntent (fixed id "presence"), re-armed by every owner
 * interaction and by BOOT_COMPLETED from stored state.
 *
 * The decisions live in NovaPresence (Kotlin): this receiver
 * only arms, cancels, and hands fires to it — on a worker
 * thread under goAsync, where NovaPresence.onAlarmFired cold-
 * inits fail-closed (NovaCron.ensureColdInit) before it reads
 * any state, exactly as a cron run does.
 */
public class NovaPresenceReceiver extends BroadcastReceiver {
    public static final String ACTION_CHECK = "com.nova.agent.PRESENCE_CHECK";

    public static final int ARM_FAILED = 0;
    public static final int ARM_INEXACT = 1;
    public static final int ARM_EXACT = 2;

    private static final String PRESENCE_ID = "presence";

    private static int requestCode() {
        int code = PRESENCE_ID.hashCode() & 0x7fffffff;
        return code == 0 ? 7 : code;
    }

    public static PendingIntent pendingIntent(Context ctx) {
        Intent i = new Intent(ctx, NovaPresenceReceiver.class);
        i.setAction(ACTION_CHECK);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(ctx, requestCode(), i, flags);
    }

    /** Register (or replace) the one presence alarm. ARM_EXACT /
     *  ARM_INEXACT (registered, Doze may delay) / ARM_FAILED. */
    public static int schedule(Context ctx, long whenMillis) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return ARM_FAILED;
        PendingIntent pi = pendingIntent(ctx);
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

    /** Read-back: true only if the presence PendingIntent exists
     *  in the system registry (same discipline as cron jobs). */
    public static boolean isScheduled(Context ctx) {
        try {
            Intent i = new Intent(ctx, NovaPresenceReceiver.class);
            i.setAction(ACTION_CHECK);
            int flags = PendingIntent.FLAG_NO_CREATE;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            return PendingIntent.getBroadcast(ctx, requestCode(), i, flags) != null;
        } catch (Exception e) {
            return false;
        }
    }

    public static void cancel(Context ctx) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = pendingIntent(ctx);
            am.cancel(pi);
            pi.cancel();
        } catch (Exception e) { Log.w("NovaPresence", "cancel failed", e); }
    }

    // ---------- receive ----------

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (intent == null || ctx == null) return;
        final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            // Android clears alarms at reboot: re-arm the one
            // presence alarm from stored state.
            final PendingResult pending = goAsync();
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (NovaCron.INSTANCE.ensureColdInit(appCtx)) {
                            NovaPresence.INSTANCE.armNext(appCtx);
                        }
                    } catch (Exception ignored) {
                        /* a receiver must never crash the process */
                    } finally {
                        if (pending != null) pending.finish();
                    }
                }
            }, "nova-presence-boot");
            t.start();
            return;
        }
        if (!ACTION_CHECK.equals(intent.getAction())) return;
        final PendingResult pending = goAsync();
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    NovaPresence.INSTANCE.onAlarmFired(appCtx);
                } catch (Exception ignored) {
                    /* onAlarmFired guards its own body; a
                       receiver must never crash the process. */
                } finally {
                    if (pending != null) pending.finish();
                }
            }
        }, "nova-presence-check");
        t.start();
    }
}
