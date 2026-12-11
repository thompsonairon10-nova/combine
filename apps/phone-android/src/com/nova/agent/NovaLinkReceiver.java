package com.nova.agent;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * vc102 (v15.5.15): the watch leg of the PC connection. The
 * ~30-minute inexact AlarmManager chain NovaLink.armWatch
 * registers lands here; the receiver is THIN by design — it
 * hands the check to NovaWorkService (ACTION_LINK_CHECK),
 * which runs NovaLink.checkNow on a worker thread under the
 * foreground service, exactly as a due cron job is handed
 * over. The check itself re-arms the next watch alarm, so
 * the chain keeps itself going.
 *
 * Not exported: the only sender is Nova's own PendingIntent.
 * No account/store work happens here — the service leg cold-
 * inits under the account seal inside NovaLink.checkNow, and
 * a signed-out check records that it did not run.
 */
public class NovaLinkReceiver extends BroadcastReceiver {
    public static final String ACTION_WATCH = "com.nova.agent.LINK_WATCH";

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (ctx == null) return;
        NovaWorkService.startLinkCheck(ctx);
    }
}
