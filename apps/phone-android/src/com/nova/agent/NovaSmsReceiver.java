package com.nova.agent;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Telephony;
import android.telephony.SmsMessage;
import android.util.Log;

/** Receives new SMS independently of whether the messaging app
 *  displays a notification, then stores the event through the
 *  notification inbox's account-sealed capture path. */
public final class NovaSmsReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null ||
                !Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(intent.getAction())) return;
        try {
            SmsMessage[] messages = Telephony.Sms.Intents.getMessagesFromIntent(intent);
            if (messages == null || messages.length == 0) return;
            String address = "";
            StringBuilder body = new StringBuilder();
            long when = 0L;
            for (SmsMessage message : messages) {
                if (message == null) continue;
                if (address.isEmpty() && message.getOriginatingAddress() != null) {
                    address = message.getOriginatingAddress();
                }
                String part = message.getMessageBody();
                if (part != null) body.append(part);
                if (when == 0L) when = message.getTimestampMillis();
            }
            if (when <= 0L) when = System.currentTimeMillis();
            NovaNotificationListener.captureSms(context, address, body.toString(), when);
        } catch (Exception e) {
            // The receiver never logs message content.
            Log.w("NovaSms", "incoming SMS broadcast could not be read", e);
        }
    }
}
