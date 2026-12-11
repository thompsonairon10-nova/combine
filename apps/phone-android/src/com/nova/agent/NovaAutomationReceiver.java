package com.nova.agent;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

/**
 * AUTOMATION ENGINE (restored 2026-11-29): the native leg
 * of the automation engine's TIME triggers — one single
 * engine alarm, modelled on NovaPresenceReceiver whole:
 * exact (setExactAndAllowWhileIdle) when the
 * SCHEDULE_EXACT_ALARM grant allows, inexact otherwise,
 * the same ARM_EXACT / ARM_INEXACT / ARM_FAILED codes, one
 * fixed PendingIntent ("automation"), re-armed by every
 * engine wake and by BOOT_COMPLETED from stored state.
 *
 * The alarm is not a scheduler: it carries no automation
 * and runs nothing itself. It only wakes the evaluator
 * (NovaAutomation.onWake) at the next due time trigger;
 * every run still flows through the shipped doors, and
 * the engine's other triggers (job outcomes, check-ins,
 * message landings) wake on their own roads and never
 * touch this receiver. The decisions live in NovaAutomation
 * (Kotlin): this receiver only arms, cancels, and hands
 * fires to it — on a worker thread under goAsync, where
 * onWake cold-inits fail-closed (NovaCron.ensureColdInit)
 * before it reads any state, exactly as a presence fire
 * or a cron run does.
 */
public class NovaAutomationReceiver extends BroadcastReceiver {
    public static final String ACTION_CHECK = "com.nova.agent.AUTOMATION_CHECK";

    public static final int ARM_FAILED = 0;
    public static final int ARM_INEXACT = 1;
    public static final int ARM_EXACT = 2;

    private static final String ENGINE_ID = "automation";

    private static int requestCode() {
        int code = ENGINE_ID.hashCode() & 0x7fffffff;
        return code == 0 ? 11 : code;
    }

    public static PendingIntent pendingIntent(Context ctx) {
        Intent i = new Intent(ctx, NovaAutomationReceiver.class);
        i.setAction(ACTION_CHECK);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(ctx, requestCode(), i, flags);
    }

    /** Register (or replace) the one engine alarm. ARM_EXACT /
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

    /** Read-back: true only if the engine PendingIntent
     *  exists in the system registry (presence discipline). */
    public static boolean isScheduled(Context ctx) {
        try {
            Intent i = new Intent(ctx, NovaAutomationReceiver.class);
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
        } catch (Exception e) { Log.w("NovaAutomation", "cancel failed", e); }
    }

    // ---------- receive ----------

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (intent == null || ctx == null) return;
        final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            // Android clears alarms at reboot: re-arm the
            // one engine alarm from stored state.
            final PendingResult pending = goAsync();
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (NovaCron.INSTANCE.ensureColdInit(appCtx)) {
                            NovaAutomation.INSTANCE.armNext(appCtx);
                        }
                    } catch (Exception ignored) {
                        /* a receiver must never crash the process */
                    } finally {
                        if (pending != null) pending.finish();
                    }
                }
            }, "nova-automation-boot");
            t.start();
            return;
        }
        if (!ACTION_CHECK.equals(intent.getAction())) return;
        final PendingResult pending = goAsync();
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    NovaAutomation.INSTANCE.onWake(appCtx, "alarm");
                } catch (Exception ignored) {
                    /* onWake guards its own body; a receiver
                       must never crash the process. */
                } finally {
                    if (pending != null) pending.finish();
                }
            }
        }, "nova-automation-check");
        t.start();
    }
}
