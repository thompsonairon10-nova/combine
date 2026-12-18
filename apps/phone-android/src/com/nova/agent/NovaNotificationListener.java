package com.nova.agent;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.provider.Telephony;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import androidx.core.app.NotificationManagerCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Set;

/**
 * v11 Scope B: Nova's notification reader. Android only delivers the
 * active-notification list to a NotificationListenerService the user
 * has explicitly granted "Notification access" — until then every
 * static here reports BLOCKED honestly instead of an empty list.
 * The bridge reaches it through these statics; the instance is set in
 * onListenerConnected and cleared in onListenerDisconnected.
 */
public class NovaNotificationListener extends NotificationListenerService {
    private static NovaNotificationListener instance;

    private static final String NOT_CONNECTED =
            "BLOCKED: Notification access is not granted yet — open notification access settings and allow Nova there, then ask me again.";

    public static boolean isConnected() { return instance != null; }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        instance = this;
    }

    @Override
    public void onListenerDisconnected() {
        if (instance == this) instance = null;
        super.onListenerDisconnected();
    }

    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        // G22 (vc60): the INBOUND leg — capture into her record.
        // The bridge's on-demand queries above are untouched.
        capturePosted(sbn);
    }

    @Override public void onNotificationRemoved(StatusBarNotification sbn) {
        captureRemoved(sbn);
    }

    // ==================================================================
    // G22 (vc60 / v15.2.3) — SHE GETS ALL NOTIFICATIONS (inbound).
    // Owner's order, 2026-11-16 12:15 EST: "she gets all
    // notifications from any app — she is the phone."
    //
    // CAPTURED RECORD: store array "notifInbox" in the ACTIVE
    // account's partition (NovaStore's loaded root — per-account
    // file by construction). Record shape:
    //   {dkey, key, pkg, app, title, text, when, category,
    //    canReply, canDismiss, groupSummary, gone, capturedAt,
    //    relayed}
    //
    // WHOLE-PHONE REMIT (owner scope confirmation, 2026-11-16
    // 12:38 EST): "I don't want text and phone messages — I
    // want ALL messages from the WHOLE phone." This capture
    // has NO app-class or package narrowing anywhere in the
    // capture → relay → digest path (audited 2026-11-16): no
    // allowlist, no messaging-only filter, the recorded
    // category is never read as a filter. Every app that posts
    // a notification is captured — Messenger, WhatsApp,
    // Instagram, Gmail, SMS, calls, system, everything — and
    // the ONLY exclusions are the quiet rules named in
    // captureInto (her own package, group summaries whose
    // children capture individually, title-and-text-empty).
    // What a NotificationListenerService technically cannot
    // reach is named in work/track-g22relay.md, never silently
    // narrowed here.
    //
    // G22-RELAY (owner refinement, 2026-11-16 12:31 EST): the
    // captured record now ALSO relays into the chat thread, in
    // her voice (NovaContext.relayCompose, spoken by
    // NovaChat.relayPendingNotifications at a turn head / on
    // entering chat). The "relayed" flag is the told-once marker
    // for that relay (D9): false at capture, set true only when
    // the relay has actually spoken/counted the record, and
    // NEVER reset by a re-post updating the record in place —
    // a re-post of the same notification is not a new telling.
    // The silent record + inbox view stand behind the relay
    // unchanged; capture itself still posts nothing anywhere.
    // newest last, cap INBOX_CAP (oldest dropped). The record is
    // the journal of record for inbound notifications: a capture
    // that ADDS a new entry also writes one NovaJournal line
    // ("notify-in"/"captured"); an UPDATE of an existing entry
    // (same dkey — Android re-posts a notification as it changes)
    // writes nothing anywhere else. That is the dedupe/quiet rule.
    //
    // BACKGROUND-QUIET (D9 law) — THE CHOICE OF RECORD: the tree
    // carries NO honest per-app importance signal for OTHER apps'
    // notifications (her own channel importance in NovaNotify is
    // about HER posts, not theirs), so NOTHING is singled out as
    // "what matters": every capture is SILENT-but-readable. No
    // chat post, no surface note, no shade post per notification —
    // ever. She knows them through (a) the bounded digest
    // NovaContext folds into her system prompt (so "what did I
    // miss" answers from this record) and (b) the Notifications
    // view (NovaScreens.notificationsInbox). If a real importance
    // signal ever exists, it can only ADD a told-once surface on
    // top of this silent record, never replace it.
    //
    // PRIVACY / SEAL (fail-closed): a capture is retained ONLY
    // when the account seal is provably open — the store is
    // loaded, the accounts registry gate is UNLOCKED, and the
    // live session id IS the loaded store's account scope
    // (shouldRetain, pure). Signed out, locked, another account's
    // partition loaded, or a cold listener process whose session
    // cannot be proven: the notification is DROPPED, not retained
    // anywhere. A cold listener process may load the PERSISTED
    // session's own partition (NovaAccounts.init +
    // NovaStore.initForAccount(session)) — that is the signed-in
    // account's own file, never another's; if the store is
    // already loaded under a different scope, nothing is switched
    // underfoot and the capture drops.
    // ==================================================================

    /** Store key of the captured record, in the account partition. */
    public static final String INBOX_KEY = "notifInbox";
    /** Captured-record cap: newest INBOX_CAP kept, oldest dropped. */
    public static final int INBOX_CAP = 100;
    /** Nova's own package: her OUTBOUND posts (G11) are not inbound. */
    public static final String OWN_PACKAGE = "com.nova.agent";

    // ---------- pure decision layer (host-fixture provable) ----------

    /** Access truth, pure: granted when the listener is connected
     *  OR the system enabled-listener set names this package
     *  (NotificationManagerCompat.getEnabledListenerPackages /
     *  the Settings.Secure string — the two reads accessGrantedNow
     *  combines). Either source alone can lag the other; granted
     *  is the union, never an invention. */
    public static boolean accessGranted(boolean connected, boolean inEnabledList) {
        return connected || inEnabledList;
    }

    /** The honest status wording, pure — the Settings row and the
     *  Notifications view both speak exactly this. Granted names
     *  what she receives; not-granted says she cannot and names
     *  the door, and never claims access she does not have. */
    public static String accessStatusText(boolean granted) {
        if (granted) {
            return "Notification access is on — Nova receives notifications from every app on this phone and keeps them in her captured record, in this account only.";
        }
        return "Notification access is NOT granted — Nova cannot receive other apps' notifications, and her captured record stays empty. Android's switch fixes it.";
    }

    /** The account seal for retention, pure: retain only into the
     *  signed-in session's OWN loaded partition. */
    public static boolean shouldRetain(boolean storeLoaded, String sessionId, String loadedScope) {
        if (!storeLoaded) return false;
        if (sessionId == null || sessionId.isEmpty()) return false;
        if (loadedScope == null) return false;
        return sessionId.equals(loadedScope);
    }

    /** Dedupe identity of a capture: the shade key when Android
     *  gives one (stable across re-posts of the same
     *  notification), else package + post time. */
    public static String dedupeKey(String pkg, String key, long when) {
        if (key != null && !key.isEmpty()) return key;
        return (pkg == null ? "" : pkg) + "|" + when;
    }

    /** Build one captured record (pure). */
    public static JSONObject recordJson(String pkg, String app, String key, String title,
                                        String text, long when, String category,
                                        boolean canReply, boolean canDismiss,
                                        boolean groupSummary, long capturedAt) {
        JSONObject o = new JSONObject();
        try {
            o.put("dkey", dedupeKey(pkg, key, when));
            o.put("key", key == null ? "" : key);
            o.put("pkg", pkg == null ? "" : pkg);
            o.put("app", app == null ? "" : app);
            o.put("title", title == null ? "" : title);
            o.put("text", text == null ? "" : text);
            o.put("when", when);
            o.put("category", category == null ? "" : category);
            o.put("canReply", canReply);
            o.put("canDismiss", canDismiss);
            o.put("groupSummary", groupSummary);
            o.put("gone", false);
            o.put("relayed", false);
            o.put("capturedAt", capturedAt);
        } catch (Exception ignored) { }
        return o;
    }

    /**
     * Fold one record into the captured record (pure). Returns
     * what happened:
     *  - "skipped-own":   Nova's own package (her outbound posts);
     *  - "skipped-group": a group summary (its children capture
     *                     individually; the summary would double);
     *  - "skipped-empty": no title and no text — nothing readable
     *                     was actually said;
     *  - "updated":       same dkey already recorded — the entry
     *                     is refreshed in place (title/text/when/
     *                     gone), never duplicated;
     *  - "added":         appended; the record is trimmed to
     *                     INBOX_CAP from the front (oldest first).
     */
    public static String captureInto(JSONArray inbox, JSONObject rec) {
        if (inbox == null || rec == null) return "skipped-empty";
        String pkg = rec.optString("pkg", "");
        if (OWN_PACKAGE.equals(pkg)) return "skipped-own";
        if (rec.optBoolean("groupSummary", false)) return "skipped-group";
        if (rec.optString("title", "").isEmpty() && rec.optString("text", "").isEmpty()) return "skipped-empty";
        String dkey = rec.optString("dkey", "");
        if (!dkey.isEmpty()) {
            for (int i = 0; i < inbox.length(); i++) {
                JSONObject e = inbox.optJSONObject(i);
                if (e != null && dkey.equals(e.optString("dkey", ""))) {
                    try {
                        e.put("title", rec.optString("title", ""));
                        e.put("text", rec.optString("text", ""));
                        e.put("when", rec.optLong("when", 0));
                        e.put("canReply", rec.optBoolean("canReply", false));
                        e.put("canDismiss", rec.optBoolean("canDismiss", false));
                        e.put("gone", false);
                        // G22-RELAY: "relayed" is deliberately NOT
                        // touched here — a re-post updating this
                        // record in place must never reset an
                        // already-relayed record back to unrelayed
                        // (it is not a new telling, D9 told-once).
                        if (!e.has("relayed")) e.put("relayed", false);
                    } catch (Exception ignored) { }
                    return "updated";
                }
            }
        }
        // G22-RELAY: a freshly captured record starts unrelayed,
        // even if the caller built it without the flag.
        try { if (!rec.has("relayed")) rec.put("relayed", false); } catch (Exception ignored) { }
        inbox.put(rec);
        while (inbox.length() > INBOX_CAP) inbox.remove(0);
        return "added";
    }

    // ---------- G22-RELAY: told-once marking (pure) ----------

    /** Relay-pending truth, pure — THE single predicate the
     *  relay composer (NovaContext.relayCompose) selects on and
     *  [markRelayed] marks on, so what is spoken/counted and
     *  what is marked can never drift apart: the record is
     *  still standing (not gone from the shade), has not been
     *  relayed yet, and actually says something (title or text
     *  non-empty — captures already skip empty posts; this is
     *  the belt on that brace for hand-built records). */
    public static boolean isRelayPending(JSONObject e) {
        if (e == null) return false;
        if (e.optBoolean("gone", false)) return false;
        if (e.optBoolean("relayed", false)) return false;
        return !e.optString("title", "").isEmpty() || !e.optString("text", "").isEmpty();
    }

    /**
     * Mark every relay-pending record in [inbox] relayed, in
     * place (pure). Returns how many were newly marked. The
     * relay composer accounts for EVERY pending record — at
     * most RELAY_MAX_ITEMS spoken, the rest counted in its one
     * closing line — so marking all pending after a compose is
     * marking exactly the spoken+counted set, no more and no
     * less: gone records and already-relayed records are never
     * touched. Persisting the array afterwards is the caller's
     * job (the store's own save path).
     */
    public static int markRelayed(JSONArray inbox) {
        if (inbox == null) return 0;
        int marked = 0;
        for (int i = 0; i < inbox.length(); i++) {
            JSONObject e = inbox.optJSONObject(i);
            if (isRelayPending(e)) {
                try { e.put("relayed", true); marked++; } catch (Exception ignored) { }
            }
        }
        return marked;
    }

    /** Mark the entry for [dkey] gone (pure). True when found. */
    public static boolean markRemoved(JSONArray inbox, String dkey) {
        if (inbox == null || dkey == null || dkey.isEmpty()) return false;
        for (int i = 0; i < inbox.length(); i++) {
            JSONObject e = inbox.optJSONObject(i);
            if (e != null && dkey.equals(e.optString("dkey", ""))) {
                try { e.put("gone", true); } catch (Exception ignored) { }
                return true;
            }
        }
        return false;
    }

    // ---------- live access truth ----------

    /** Granted, read live: the listener's own connected state OR
     *  the system's enabled-listener packages naming Nova
     *  (NotificationManagerCompat.getEnabledListenerPackages,
     *  with the Settings.Secure string as the fallback read the
     *  tree already uses). Never a cached or assumed answer. */
    public static boolean accessGrantedNow(Context ctx) {
        if (isConnected()) return true;
        if (ctx == null) return false;
        try {
            Set<String> pkgs = NotificationManagerCompat.getEnabledListenerPackages(ctx);
            if (pkgs != null && pkgs.contains(ctx.getPackageName())) return true;
        } catch (Exception ignored) { }
        try {
            String s = Settings.Secure.getString(ctx.getContentResolver(), "enabled_notification_listeners");
            if (s != null && s.contains(ctx.getPackageName())) return true;
        } catch (Exception ignored) { }
        return false;
    }

    // ---------- capture (device side) ----------

    /** The seal, live: the persisted session's gate is UNLOCKED
     *  and the loaded store IS that session's partition. A cold
     *  listener process loads that partition itself; a store
     *  loaded under another scope is never switched underfoot. */
    private boolean sealOpen() {
        return sealOpen(getApplicationContext());
    }

    private static boolean sealOpen(Context context) {
        try {
            Context app = context == null ? null : context.getApplicationContext();
            if (app == null) return false;
            NovaAccounts.INSTANCE.init(app);
            if (NovaAccounts.INSTANCE.gate() != NovaLoginLogic.Gate.UNLOCKED) return false;
            String session = NovaAccounts.INSTANCE.sessionId();
            if (session == null || session.isEmpty()) return false;
            if (!NovaStore.INSTANCE.isLoaded()) {
                NovaStore.INSTANCE.initForAccount(app.getFilesDir(), session);
            }
            return shouldRetain(NovaStore.INSTANCE.isLoaded(), session, NovaStore.INSTANCE.getAccountScope());
        } catch (Exception e) {
            return false;
        }
    }

    private static JSONArray inbox() {
        try {
            JSONObject root = NovaStore.INSTANCE.store();
            JSONArray arr = root.optJSONArray(INBOX_KEY);
            if (arr == null) {
                arr = new JSONArray();
                root.put(INBOX_KEY, arr);
            }
            return arr;
        } catch (Exception e) {
            return null;
        }
    }

    private String appLabel(String pkg) {
        return appLabel(getApplicationContext(), pkg);
    }

    private static String appLabel(Context context, String pkg) {
        if (pkg == null || pkg.isEmpty()) return "";
        try {
            PackageManager pm = context.getPackageManager();
            CharSequence label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
            return label == null ? pkg : label.toString();
        } catch (Exception e) {
            return pkg;
        }
    }

    /** Capture-only SMS monitor entry. The SMS broadcast can arrive
     *  before Nova's notification listener starts, so it opens only
     *  the persisted signed-in account partition and fails closed
     *  when that account is locked or the runtime grant is absent. */
    public static void captureSms(Context context, String address, String body, long whenMs) {
        try {
            Context app = context == null ? null : context.getApplicationContext();
            if (app == null || address == null || address.trim().isEmpty() ||
                    body == null || body.trim().isEmpty()) return;
            if (android.os.Build.VERSION.SDK_INT >= 23 &&
                    app.checkSelfPermission(android.Manifest.permission.RECEIVE_SMS) != PackageManager.PERMISSION_GRANTED) return;
            if (!sealOpen(app)) return;
            JSONArray rows = inbox();
            if (rows == null) return;
            String pkg = Telephony.Sms.getDefaultSmsPackage(app);
            if (pkg == null || pkg.isEmpty()) pkg = "sms.inbox";
            JSONObject rec = recordJson(pkg, appLabel(app, pkg), smsEventKey(address, body, whenMs),
                    address.trim(), body.trim(), whenMs, "sms", false, false, false,
                    System.currentTimeMillis());
            rec.put("smsBroadcast", true);
            rec.put("smsNotificationSeen", false);
            JSONObject twin = findSmsTwin(rows, rec, false);
            if (twin != null) {
                // The normal notification listener may have seen
                // this text first. Mark that same row; don't create
                // a second inbox entry for the SMS broadcast.
                twin.put("smsBroadcast", true);
                offerSmsAutoReply(app, twin);
                NovaStore.INSTANCE.saveSoon();
                return;
            }
            String outcome = captureInto(rows, rec);
            if ("added".equals(outcome)) {
                NovaStore.INSTANCE.saveSoon();
                // Do not copy message bodies or phone numbers into
                // the journal; the account-sealed inbox is the
                // content store.
                NovaJournal.INSTANCE.write("sms-in", "captured", "A new SMS was captured in the signed-in account inbox.");
                offerSmsAutoReply(app, rec);
            } else if ("updated".equals(outcome)) {
                NovaStore.INSTANCE.saveSoon();
            }
        } catch (Exception e) {
            Log.w("NovaNotif", "incoming SMS capture failed", e);
        }
    }

    /** Offer a broadcast-captured SMS to the same rule engine as
     *  notification captures. Persist the offered marker first so
     *  a later SMS-app notification cannot dispatch the same text
     *  a second time. AutoReply enforces its master, allowlist,
     *  never-line, and send-time recheck rules. */
    private static void offerSmsAutoReply(Context context, JSONObject rec) {
        if (context == null || rec == null) return;
        try {
            synchronized (rec) {
                if (rec.optBoolean("smsAutoReplyOffered", false)) return;
                rec.put("smsAutoReplyOffered", true);
            }
            NovaStore.INSTANCE.saveSoon();
            NovaAutoReply.INSTANCE.onCaptured(context, rec, rec.optString("key", ""));
        } catch (Exception e) {
            Log.w("NovaNotif", "incoming SMS auto-reply hook failed", e);
        }
    }

    private static String smsEventKey(String address, String body, long whenMs) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((address.trim() + "\n" + whenMs + "\n" + body.trim()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder("sms:");
            for (int i = 0; i < 12; i++) out.append(String.format(java.util.Locale.ROOT, "%02x", digest[i]));
            return out.toString();
        } catch (Exception e) {
            return "sms:" + address.trim() + ":" + whenMs;
        }
    }

    /** Match the broadcast and messaging-app notification copies of
     *  the same SMS, using exact sender/body and a small timestamp
     *  window. The package must be the configured default SMS app. */
    private static JSONObject findSmsTwin(JSONArray rows, JSONObject candidate, boolean requireBroadcast) {
        if (rows == null || candidate == null) return null;
        String pkg = candidate.optString("pkg", "");
        String sender = candidate.optString("title", "").trim();
        String text = candidate.optString("text", "").trim();
        long when = candidate.optLong("when", 0L);
        for (int i = rows.length() - 1; i >= 0; i--) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null || !pkg.equals(row.optString("pkg", ""))) continue;
            if (requireBroadcast && !row.optBoolean("smsBroadcast", false)) continue;
            if (!sender.equalsIgnoreCase(row.optString("title", "").trim())) continue;
            if (!text.equals(row.optString("text", "").trim())) continue;
            long delta = Math.abs(when - row.optLong("when", 0L));
            if (delta <= 5L * 60L * 1000L) return row;
        }
        return null;
    }

    /** Merge a later SMS-app notification into a row already captured
     *  from SMS_RECEIVED. Returns sms-added once so the existing
     *  notification-based route can run if the SMS hook did not. */
    private static String mergeSmsNotification(JSONArray rows, JSONObject rec) {
        String pkg = rec.optString("pkg", "");
        if (pkg.isEmpty()) return null;
        JSONObject sms = findSmsTwin(rows, rec, true);
        if (sms == null) return null;
        boolean firstNotification = !sms.optBoolean("smsNotificationSeen", false);
        try {
            sms.put("key", rec.optString("key", ""));
            sms.put("category", rec.optString("category", ""));
            sms.put("canReply", rec.optBoolean("canReply", false));
            sms.put("canDismiss", rec.optBoolean("canDismiss", false));
            sms.put("smsNotificationSeen", true);
            sms.put("gone", false);
        } catch (Exception ignored) { }
        return firstNotification && !sms.optBoolean("smsAutoReplyOffered", false)
                ? "sms-added" : "updated";
    }

    private void capturePosted(StatusBarNotification sbn) {
        try {
            if (sbn == null) return;
            String pkg = sbn.getPackageName() == null ? "" : sbn.getPackageName();
            if (OWN_PACKAGE.equals(pkg)) return;
            Notification n = sbn.getNotification();
            String title = "", text = "", category = "";
            boolean canReply = false, canDismiss = false, groupSummary = false;
            if (n != null) {
                Bundle extras = n.extras;
                title = extraText(extras, Notification.EXTRA_TITLE);
                text = extraText(extras, Notification.EXTRA_TEXT);
                if (text.isEmpty()) text = extraText(extras, Notification.EXTRA_BIG_TEXT);
                if (text.isEmpty()) {
                    // vc88 relays fix (Change 4b): inbox-style
                    // notifications carry their content in
                    // EXTRA_TEXT_LINES, which was never read —
                    // such posts relayed title-only or dropped
                    // as empty despite having readable content.
                    try {
                        CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
                        if (lines != null) {
                            StringBuilder sb2 = new StringBuilder();
                            for (CharSequence l : lines) {
                                if (l != null) {
                                    if (sb2.length() > 0) sb2.append("\n");
                                    sb2.append(l);
                                }
                            }
                            text = sb2.toString();
                        }
                    } catch (Exception ignored) { }
                }
                canReply = replyAction(n) != null;
                canDismiss = (n.flags & Notification.FLAG_NO_CLEAR) == 0 || !sbn.isOngoing();
                groupSummary = (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0;
                category = n.category == null ? "" : n.category;
            }
            long when = 0;
            try { when = sbn.getPostTime(); } catch (Exception ignored) { }
            JSONObject rec = recordJson(pkg, appLabel(pkg), sbn.getKey(), title, text, when,
                    category, canReply, canDismiss, groupSummary, System.currentTimeMillis());
            if (!sealOpen()) return; // fail-closed: signed out / sealed — not retained
            JSONArray inbox = inbox();
            if (inbox == null) return;
            String outcome = mergeSmsNotification(inbox, rec);
            if (outcome == null) outcome = captureInto(inbox, rec);
            // AUTONOMOUS REPLY (owner order, 2026-11-23 07:11 EST):
            // a NEW capture (never a re-post "updated") is offered
            // to the reply rule engine. The engine reads its rules
            // fresh, spawns its own thread, and is inert while its
            // master switch is off. Wrapped like every capture leg:
            // a failure in that piece never breaks capture.
            if ("added".equals(outcome) || "sms-added".equals(outcome)) {
                try {
                    if ("sms-added".equals(outcome)) {
                        JSONObject smsTwin = findSmsTwin(inbox, rec, true);
                        if (smsTwin != null) smsTwin.put("smsAutoReplyOffered", true);
                        offerSmsAutoReply(getApplicationContext(), rec);
                    } else if (isDefaultSmsPackage(getApplicationContext(), pkg)) {
                        offerSmsAutoReply(getApplicationContext(), rec);
                    } else {
                        NovaAutoReply.INSTANCE.onCaptured(getApplicationContext(), rec, sbn.getKey());
                    }
                } catch (Exception ignored) { }
            }
            if ("added".equals(outcome) || "sms-added".equals(outcome)) {
                NovaStore.INSTANCE.saveSoon();
            }
            if ("added".equals(outcome)) {
                try {
                    String line = (rec.optString("app", "").isEmpty() ? pkg : rec.optString("app", ""))
                            + " — " + title + (text.isEmpty() ? "" : ": " + text);
                    if (line.length() > 160) line = line.substring(0, 160);
                    NovaJournal.INSTANCE.write("notify-in", "captured", line);
                } catch (Exception ignored) { }
                // Universal bot trigger path: newly created bots
                // bind to this typed notification event through
                // their stored triggerRoute. The router receives
                // metadata only and never reads/replies to content.
                try {
                    NovaBotRegistry.INSTANCE.onNotification(getApplicationContext(), rec);
                } catch (Exception ignored) { }
            } else if ("updated".equals(outcome)) {
                NovaStore.INSTANCE.saveSoon();
            }
        } catch (Exception e) {
            Log.w("NovaNotif", "inbound capture failed", e);
        }
    }

    private static boolean isDefaultSmsPackage(Context context, String pkg) {
        try {
            String smsPkg = Telephony.Sms.getDefaultSmsPackage(context);
            return smsPkg != null && !smsPkg.isEmpty() && smsPkg.equals(pkg);
        } catch (Exception ignored) {
            return false;
        }
    }

    private void captureRemoved(StatusBarNotification sbn) {
        try {
            if (sbn == null) return;
            if (!sealOpen()) return;
            JSONArray inbox = inbox();
            if (inbox == null) return;
            String dkey = dedupeKey(sbn.getPackageName(), sbn.getKey(), 0);
            if (markRemoved(inbox, dkey)) NovaStore.INSTANCE.saveSoon();
        } catch (Exception e) {
            Log.w("NovaNotif", "inbound removal mark failed", e);
        }
    }

    private static String extraText(Bundle extras, String key) {
        if (extras == null) return "";
        try {
            CharSequence cs = extras.getCharSequence(key);
            return cs == null ? "" : cs.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** The notification action that accepts a RemoteInput reply, or null. */
    private static Notification.Action replyAction(Notification n) {
        if (n == null || n.actions == null) return null;
        for (Notification.Action a : n.actions) {
            if (a == null) continue;
            try {
                RemoteInput[] ris = a.getRemoteInputs();
                if (ris != null && ris.length > 0) return a;
            } catch (Exception ignored) { }
        }
        return null;
    }

    /* v11.1.1 (G2-m2): set when the getActiveNotifications() QUERY
       itself fails (throws, or returns null) — mirrors the
       traversalFailed pattern in NovaAccessibilityService so callers
       can distinguish "the query failed" from "searched the list and
       the notification is not there", which a bare null return from
       findByKey used to conflate. Reset at the start of every query. */
    private static boolean queryFailed;
    private static String queryFailureDetail;

    static boolean lastQueryFailed() { return queryFailed; }
    static String lastQueryFailureDetail() { return queryFailureDetail; }

    private static StatusBarNotification findByKey(String key) {
        queryFailed = false;
        queryFailureDetail = null;
        if (instance == null || key == null) return null;
        try {
            StatusBarNotification[] all = instance.getActiveNotifications();
            if (all == null) {
                queryFailed = true;
                queryFailureDetail = "Android returned no active-notification list";
                Log.w("NovaNotif", "getActiveNotifications() returned null");
                return null;
            }
            for (StatusBarNotification sbn : all) {
                if (sbn != null && key.equals(sbn.getKey())) return sbn;
            }
        } catch (Exception e) {
            queryFailed = true;
            queryFailureDetail = e.getMessage() == null ? e.toString() : e.getMessage();
            Log.w("NovaNotif", "getActiveNotifications() failed", e);
        }
        return null;
    }

    /* The honest result when findByKey came back empty: a query
       failure is reported as a failure to CHECK (with the manual
       retry implied), never as the notification being absent. */
    private static String missingNotificationResult() {
        if (queryFailed) {
            return "BLOCKED: I could not check your notifications \u2014 asking Android for the active notification list failed (" + queryFailureDetail + "), so I can't honestly say that notification is gone. Try again in a moment.";
        }
        return "BLOCKED: I could not find a notification with that key \u2014 it may already be gone.";
    }

    /**
     * JSON array string of the active notifications, each
     * {"key","pkg","title","text","when","canReply","canDismiss"},
     * or a BLOCKED: protocol string when the listener is not connected.
     */
    public static String activeJson() {
        if (instance == null) return NOT_CONNECTED;
        try {
            StatusBarNotification[] all = instance.getActiveNotifications();
            if (all == null) return "BLOCKED: Reading notifications failed: Android returned no active-notification list.";
            JSONArray out = new JSONArray();
            {
                for (StatusBarNotification sbn : all) {
                    if (sbn == null) continue;
                    Notification n = sbn.getNotification();
                    JSONObject o = new JSONObject();
                    o.put("key", sbn.getKey());
                    o.put("pkg", sbn.getPackageName() == null ? "" : sbn.getPackageName());
                    String title = "", text = "";
                    long when = 0;
                    boolean canReply = false, canDismiss = false;
                    if (n != null) {
                        Bundle extras = n.extras;
                        title = extraText(extras, Notification.EXTRA_TITLE);
                        text = extraText(extras, Notification.EXTRA_TEXT);
                        if (text.length() == 0) text = extraText(extras, Notification.EXTRA_BIG_TEXT);
                        canReply = replyAction(n) != null;
                        canDismiss = (n.flags & Notification.FLAG_NO_CLEAR) == 0 || !sbn.isOngoing();
                    }
                    try { when = sbn.getPostTime(); } catch (Exception ignored) { }
                    o.put("title", title);
                    o.put("text", text);
                    o.put("when", when);
                    o.put("canReply", canReply);
                    o.put("canDismiss", canDismiss);
                    out.put(o);
                }
            }
            return out.toString();
        } catch (Exception e) {
            return "BLOCKED: Reading notifications failed: " + e.getMessage();
        }
    }

    public static String dismiss(String key) {
        if (instance == null) return NOT_CONNECTED;
        if (key == null || key.trim().isEmpty()) return "BLOCKED: No notification key given.";
        try {
            if (findByKey(key) == null) return missingNotificationResult();
            instance.cancelNotification(key);
            return "OK: Dismissed that notification.";
        } catch (Exception e) {
            return "BLOCKED: Dismissing that notification failed: " + e.getMessage();
        }
    }

    public static String dismissAll() {
        if (instance == null) return NOT_CONNECTED;
        try {
            instance.cancelAllNotifications();
            return "OK: Dismissed all notifications I am allowed to clear.";
        } catch (Exception e) {
            return "BLOCKED: Dismissing notifications failed: " + e.getMessage();
        }
    }

    public static String reply(String key, String text) {
        if (instance == null) return NOT_CONNECTED;
        if (key == null || key.trim().isEmpty()) return "BLOCKED: No notification key given.";
        if (text == null || text.trim().isEmpty()) return "BLOCKED: No reply text given.";
        try {
            StatusBarNotification sbn = findByKey(key);
            if (sbn == null) return missingNotificationResult();
            Notification.Action action = replyAction(sbn.getNotification());
            if (action == null) return "BLOCKED: That notification has no reply action, so I cannot reply to it from here.";
            RemoteInput[] ris = action.getRemoteInputs();
            Intent intent = new Intent();
            Bundle results = new Bundle();
            for (RemoteInput ri : ris) {
                if (ri != null) results.putCharSequence(ri.getResultKey(), text);
            }
            RemoteInput.addResultsToIntent(ris, intent, results);
            PendingIntent pi = action.actionIntent;
            if (pi == null) return "BLOCKED: That notification's reply action has no intent to send.";
            pi.send(instance, 0, intent);
            return "OK: Reply sent.";
        } catch (Exception e) {
            return "BLOCKED: Sending that reply failed: " + e.getMessage();
        }
    }
}
