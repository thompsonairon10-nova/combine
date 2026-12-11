package com.nova.agent;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * Shared notification-posting plumbing — the ONE body of
 * record for the reminders channel and the open-the-app
 * pending intent (cleanup Class 7, 2026-11-24).
 * NovaBlueprintReceiver, NovaCronReceiver and
 * NovaReminderReceiver each carried identical copies of both
 * blocks; all three now come here. NovaWorkService carries
 * the same intent block INLINE still: Vc88PresenceFixture
 * pins the "com.nova.agent.NovaMainActivity" literal in
 * NovaWorkService's own text (its buildNotification leg) —
 * moving it is a gate re-pin, held for the parent's sign-off
 * (cleanup BUILD-REPORT, Pending parent sign-offs).
 * What stays at each call site, by design: the
 * builder head (the small/large icon lines are pinned per file
 * by Vc89NotifyIconFixture), each post's own title/text/style,
 * and the notify call itself (Vc88PresenceFixture pins the
 * channel id + notify shape per receiver).
 */
public final class NovaNotifyPost {

    private NovaNotifyPost() { }

    /** Ensure the shared "nova_reminders" channel stands. */
    static void ensureRemindersChannel(NotificationManager nm) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel("nova_reminders", "Nova reminders", NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription("Reminders and updates from Nova");
            nm.createNotificationChannel(ch);
        }
    }

    /** The tap-through intent every Nova notification carries:
     *  open her main face. */
    static PendingIntent openApp(Context ctx, int requestCode) {
        return openApp(ctx, requestCode, null, null);
    }

    /** As [openApp], plus one string extra when it is named
     *  and non-empty (NovaReminderReceiver's book sibling). */
    static PendingIntent openApp(Context ctx, int requestCode, String extraKey, String extraValue) {
        Intent open = new Intent(Intent.ACTION_MAIN);
        open.setClassName(ctx.getPackageName(), "com.nova.agent.NovaMainActivity");
        open.addCategory(Intent.CATEGORY_LAUNCHER);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (extraKey != null && extraValue != null && extraValue.length() > 0) {
            open.putExtra(extraKey, extraValue);
        }
        int pflags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) pflags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(ctx, requestCode, open, pflags);
    }
}
