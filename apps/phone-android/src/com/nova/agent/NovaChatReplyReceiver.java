package com.nova.agent;

import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import java.util.HashMap;
import java.util.Map;

/**
 * G11 (vc60/v15.2.3) — the inline-reply door for Nova's chat
 * notifications (work/investigate-notify.md §3.4). The Reply
 * action on a `nova_chat` notification fires an explicit,
 * non-exported broadcast here with the owner's typed text in
 * the RemoteInput result.
 *
 * This receiver is THIN by design: extract the RemoteInput
 * text + the chat/scope extras, run NovaNotify's pure
 * replyRoute validation, then delegate to
 * NovaNotify.deliverReply — which owns the account seal
 * (fail-closed), the cold-process store init, the shade ack,
 * and the NovaWorkService handoff. The send itself goes
 * through NovaChat.sendUser (inside the service / the
 * deliverReply fallback) — never a direct transcript write
 * from here.
 *
 * goAsync() + a worker thread: deliverReply may cold-init the
 * store and start a foreground service; neither belongs on the
 * broadcast main thread, and the pending result keeps the
 * process alive until the handoff is done (the FGS then owns
 * process life for the turn itself; if the FGS start is
 * refused, deliverReply's direct-sendUser fallback runs on
 * this same thread and is journalled as such).
 */
public class NovaChatReplyReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (ctx == null || intent == null) return;
        if (!NovaNotify.ACTION_REPLY.equals(intent.getAction())) return;

        Bundle results = RemoteInput.getResultsFromIntent(intent);
        CharSequence cs = results == null ? null : results.getCharSequence(NovaNotify.KEY_REPLY);
        final String text = cs == null ? "" : cs.toString();
        final String chatId = intent.getStringExtra(NovaNotify.EXTRA_CHAT_ID);
        final String scope = intent.getStringExtra(NovaNotify.EXTRA_SCOPE);

        /* Validation first (pure, NovaNotify.replyRoute). The
           scope leg is checked against the live session read
           from NovaAccounts — a registry that cannot be read
           yields an empty session, which fails closed for any
           real (non-empty) scope; deliverReply re-runs the
           full seal before writing regardless. */
        String session = "";
        try {
            NovaAccounts.INSTANCE.init(ctx);
            session = NovaAccounts.INSTANCE.sessionId();
            if (session == null) session = "";
        } catch (Exception ignored) {
            session = "";
        }
        Map<String, String> extras = new HashMap<String, String>();
        extras.put(NovaNotify.EXTRA_CHAT_ID, chatId);
        extras.put(NovaNotify.EXTRA_SCOPE, scope);
        NovaNotify.ReplyRoute route = NovaNotify.INSTANCE.replyRoute(extras, text, session);
        if (route instanceof NovaNotify.ReplyRoute.Reject) {
            /* Blank / missing-chat rejects stop here, before any
               thread is spawned. A SCOPE reject does not stop:
               it falls through to deliverReply, whose seal owns
               the in-place wasn't-sent update (§3.4.2) —
               returning here would leave the shade offering a
               reply that silently went nowhere. */
            String reason = ((NovaNotify.ReplyRoute.Reject) route).getReason();
            if (!"scope mismatch".equals(reason)) return;
            deliverAsync(ctx, chatId == null ? "" : chatId, scope == null ? "" : scope, text);
            return;
        }
        NovaNotify.ReplyRoute.Route ok = (NovaNotify.ReplyRoute.Route) route;
        deliverAsync(ctx, ok.getChatId(), scope == null ? "" : scope, ok.getText());
    }

    /** goAsync + worker thread: the pending result keeps the
     *  process alive until deliverReply has handed the reply
     *  to the foreground service (or run its journalled
     *  direct-send fallback). */
    private void deliverAsync(Context ctx, final String chatId, final String scope, final String text) {
        final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        final PendingResult pending = goAsync();
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    NovaNotify.INSTANCE.deliverReply(appCtx, chatId, scope, text);
                } catch (Exception ignored) {
                    /* deliverReply journals its own failures;
                       a receiver must never crash the process. */
                } finally {
                    if (pending != null) pending.finish();
                }
            }
        }, "nova-chat-reply-receiver");
        t.start();
    }
}
