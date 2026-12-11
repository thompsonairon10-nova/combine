package com.nova.agent;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

/**
 * BUILD 94 (owner's words, 2026-11-28): the native leg of
 * the rollback auto-save — one single alarm, modelled on
 * NovaPresenceReceiver's arming discipline whole: exact
 * (setExactAndAllowWhileIdle) when the SCHEDULE_EXACT_ALARM
 * grant allows, inexact (setAndAllowWhileIdle) otherwise,
 * the same ARM_EXACT / ARM_INEXACT / ARM_FAILED codes.
 * There is exactly one rollback-auto-save PendingIntent
 * (fixed id "rollback-autosave"), re-armed by every fire,
 * by the Rollback section's interval change, by owner
 * interaction, and by BOOT_COMPLETED from stored state —
 * the schedule survives restarts; no service stands
 * always-on for it.
 *
 * The decisions live in NovaCabinetDoors / NovaRollbackAutoSave
 * (Kotlin): this receiver only arms, cancels, and hands
 * fires to them — on a worker thread under goAsync, where
 * the fire cold-inits fail-closed (NovaCron.ensureColdInit)
 * before it reads any state, exactly as a cron run does.
 */
public class NovaRollbackReceiver extends BroadcastReceiver {
    public static final String ACTION_FIRE = "com.nova.agent.ROLLBACK_AUTOSAVE";

    public static final int ARM_FAILED = 0;
    public static final int ARM_INEXACT = 1;
    public static final int ARM_EXACT = 2;

    private static final String AUTOSAVE_ID = "rollback-autosave";

    private static int requestCode() {
        int code = AUTOSAVE_ID.hashCode() & 0x7fffffff;
        return code == 0 ? 11 : code;
    }

    public static PendingIntent pendingIntent(Context ctx) {
        Intent i = new Intent(ctx, NovaRollbackReceiver.class);
        i.setAction(ACTION_FIRE);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(ctx, requestCode(), i, flags);
    }

    /** Register (or replace) the one auto-save alarm.
     *  ARM_EXACT / ARM_INEXACT (registered, Doze may delay)
     *  / ARM_FAILED. */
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

    /** Read-back: true only if the auto-save PendingIntent
     *  exists in the system registry. */
    public static boolean isScheduled(Context ctx) {
        try {
            Intent i = new Intent(ctx, NovaRollbackReceiver.class);
            i.setAction(ACTION_FIRE);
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
        } catch (Exception e) { Log.w("NovaRollback", "cancel failed", e); }
    }

    // ---------- receive ----------

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (intent == null || ctx == null) return;
        final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            // Android clears alarms at reboot: re-arm the one
            // auto-save alarm from stored state.
            final PendingResult pending = goAsync();
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (NovaCron.INSTANCE.ensureColdInit(appCtx)) {
                            NovaRollbackAutoSave.INSTANCE.armNext(appCtx);
                        }
                    } catch (Exception ignored) {
                        /* a receiver must never crash the process */
                    } finally {
                        if (pending != null) pending.finish();
                    }
                }
            }, "nova-rollback-boot");
            t.start();
            return;
        }
        if (!ACTION_FIRE.equals(intent.getAction())) return;
        final PendingResult pending = goAsync();
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    NovaRollbackAutoSave.INSTANCE.onAlarmFired(appCtx);
                } catch (Exception ignored) {
                    /* onAlarmFired guards its own body; a
                       receiver must never crash the process. */
                } finally {
                    if (pending != null) pending.finish();
                }
            }
        }, "nova-rollback-autosave");
        t.start();
    }
}
