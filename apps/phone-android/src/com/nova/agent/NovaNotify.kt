package com.nova.agent

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle

/**
 * NovaNotify — G11 (vc60/v15.2.3): heads-up chat notifications
 * with an inline reply, per work/investigate-notify.md §3.
 *
 * The notification is a WINDOW, not a place: her turn's reply is
 * posted on the dedicated `nova_chat` channel (IMPORTANCE_HIGH)
 * when — and only when — the owner is not already looking at
 * that chat; a reply typed into the shade re-enters the chat
 * through the ONE door (`NovaChat.sendUser`, via the
 * NovaWorkService handoff in [deliverReply]), and the thread
 * stays the complete record.
 *
 * Gates, all re-checked at post time in [postTurnReply] and
 * journalled either way (no silent drops):
 *  - the Settings notifications toggle (`settings.notifications`),
 *  - POST_NOTIFICATIONS on API 33+ (the poster NEVER asks — a
 *    turn thread / receiver has no dialog surface; the re-ask
 *    door lives on the Settings notifications page),
 *  - foreground suppression (owner law 2026-11-18, carried by
 *    BOTH vc80 and vc83 in their lanes; vc87 union keeps both
 *    enforcements of the one rule): no notification from Nova
 *    while he is IN the app, on ANY screen. The gate is
 *    [appForeground] — maintained by NovaMainActivity's
 *    onResume/onPause writers AND by the whole-app lifecycle
 *    counter [installAppForegroundTracking] installs on the
 *    Application; the cross-process poster reads the marker
 *    file instead (NovaForegroundMarker — same lifecycle
 *    moments, [FOREGROUND_MARKER_TTL_MS] freshness). This
 *    supersedes the old same-chat-only rule: [foregroundChatId]
 *    remains for the per-chat cancel-on-open, but it is no
 *    longer the posting gate.
 *  - the store still loaded (a reply never posts out of a
 *    sealed / signed-out account).
 *
 * The reply funnel is fail-closed on the account seal: the
 * broadcast's account-scope extra must match the live session
 * (`NovaAccounts` gate UNLOCKED + sessionId), or nothing is
 * written anywhere and the notification is updated in place
 * with the wasn't-sent line.
 */
object NovaNotify {

    // vc89 Change 13: her notifications carry HIS mark as the
    // small icon. This pipeline generates no app R class (aapt2
    // link runs without --java; only library R classes exist),
    // so — like every other surface in this tree — the drawable
    // resolves BY NAME.
    // Notification-logo fix (owner order, 2026-11-26): NO
    // large icon — the right-side logo picture is off every
    // notification; the small icon on the left is the only one.
    // The large-icon helper is removed with its callers.
    private fun notifySmallIcon(ctx: Context): Int =
        ctx.resources.getIdentifier("ic_nova_notify", "drawable", ctx.packageName)

    const val CHANNEL_ID = "nova_chat"
    const val KEY_REPLY = "nova_reply"
    const val ACTION_REPLY = "com.nova.agent.CHAT_REPLY"
    const val EXTRA_CHAT_ID = "chatId"
    const val EXTRA_SCOPE = "scope"
    const val EXTRA_NOTIF_ID = "notifId"
    const val EXTRA_OPEN_CHAT_ID = "openChatId"

    /** vc129 §7.3: the book reminder's tap landing — a
     *  sibling of [EXTRA_OPEN_CHAT_ID] on the shade post's
     *  content intent, carrying the customer id a book
     *  reminder belongs to. Read in NovaMainActivity
     *  .onNewIntent beside the openChatId read: when it
     *  rides, the tap lands on the Book screen + that
     *  customer's record instead of the chat. The
     *  chat-open path is untouched. */
    const val EXTRA_OPEN_BOOK_CUSTOMER = "openBookCustomer"

    /**
     * vc129 §7.3 / fixture B11: the pure parsing seam for
     * the tap landing. A reminder's provenance is
     * (source, sourceRef); for book reminders sourceRef is
     * "<customerId>/<taskId>" (the planner's book leg).
     * Returns the customerId when — and only when —
     * [source] is exactly "book" and [sourceRef] parses
     * as two non-empty parts around the first '/';
     * anything else (another source, a null/blank/malformed
     * ref) returns null and the post carries no book extra.
     */
    fun openBookCustomerFor(source: String?, sourceRef: String?): String? {
        if (source != "book") return null
        val ref = sourceRef?.trim().orEmpty()
        if (ref.isEmpty()) return null
        val slash = ref.indexOf('/')
        if (slash <= 0 || slash >= ref.length - 1) return null
        val customerId = ref.substring(0, slash).trim()
        val taskId = ref.substring(slash + 1).trim()
        return if (customerId.isNotEmpty() && taskId.isNotEmpty()) customerId else null
    }

    /** The wasn't-sent line (spec §3.4.2), verbatim. */
    const val WASNT_SENT_TEXT =
        "That reply wasn't sent — Nova is signed out / the account changed. Open Nova to continue."

    /** Shade cap: the full reply lives in the thread; the
     *  notification only windows the first ~1,000 chars. */
    private const val MAX_SHADE_CHARS = 1000

    /**
     * The chat the owner is currently reading in the foreground,
     * or null when Nova is backgrounded / on any other surface.
     * Set/cleared by NovaMainActivity (chat track, spec §3.5).
     * Kept for the per-chat cancel-on-open; since vc83 it is
     * NOT the posting gate — [appForeground] is.
     */
    @Volatile var foregroundChatId: String? = null

    /**
     * vc80: is Nova's app in the foreground AT ALL (any screen,
     * any activity)? The charter 11d rule of record: her
     * notifications show ONLY when he is NOT in the app, so a
     * true value here suppresses every turn-reply post with the
     * reason "app-foreground" (see the 6-arg [suppressionReason]).
     * Maintained by the lifecycle counter installed by
     * [installAppForegroundTracking] and by the explicit
     * [onAppForegrounded] / [onAppBackgrounded] writers.
     */
    @Volatile var appForeground: Boolean = false

    /** Explicit writer for the app-foreground state — the
     *  NovaMainActivity onResume leg (coordinator landing). */
    fun onAppForegrounded() {
        appForeground = true
    }

    /** Explicit writer for the app-foreground state — the
     *  NovaMainActivity onPause leg (coordinator landing). The
     *  lifecycle counter below is the authority while several
     *  activities overlap; this writer only ever clears the
     *  flag when no started activity remains, which the counter
     *  check enforces. */
    fun onAppBackgrounded() {
        if (startedActivities <= 0) appForeground = false
    }

    // ---------- whole-app foreground tracking (in-file route) ----------

    /** Started-activity counter behind [appForeground]: >0
     *  means SOME activity of this app is started, i.e. the app
     *  is in the foreground on SOME screen — exactly the
     *  charter 11d test, wider than the same-chat flag. */
    @Volatile private var startedActivities = 0

    @Volatile private var trackingInstalled = false

    private val foregroundCallbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            startedActivities++
            appForeground = true
        }

        override fun onActivityStopped(activity: Activity) {
            startedActivities--
            if (startedActivities <= 0) {
                startedActivities = 0
                appForeground = false
            }
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
        override fun onActivityResumed(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    }

    /**
     * Install the whole-app foreground counter on the
     * Application behind [ctx]. Idempotent and fail-silent: a
     * context that cannot reach an Application simply leaves
     * the explicit writers (and the same-chat rule) in charge.
     * Called from the posting/channel paths, which always hold
     * a real Context before any post can happen.
     */
    fun installAppForegroundTracking(ctx: Context) {
        if (trackingInstalled) return
        synchronized(this) {
            if (trackingInstalled) return
            val app = ctx.applicationContext as? Application ?: return
            try {
                app.registerActivityLifecycleCallbacks(foregroundCallbacks)
                trackingInstalled = true
            } catch (e: Exception) {
                // Tracking is an enforcement aid, never a
                // posting gate of its own — a failure here must
                // not take the poster down.
            }
        }
    }
    /**
     * vc83 item 1 (vc87 union): the cross-process half of the
     * foreground law. [appForeground] above is THE posting
     * gate inside this process; the cross-process poster
     * (NovaReminderReceiver) reads the marker file instead
     * (NovaForegroundMarker — same lifecycle moments,
     * maintained by NovaMainActivity's onResume/onPause).
     */
/** Milliseconds a foreground marker stays believable
     *  without a heartbeat refresh (3 × the 20 s heartbeat
     *  NovaMainActivity writes while resumed). */
    const val FOREGROUND_MARKER_TTL_MS: Long = 60_000L

    /**
     * Is a marker timestamp proof he is in the app right
     * now? Pure. Missing (<= 0), future-dated, or older than
     * the TTL all say no — fail toward posting, never toward
     * swallowing. NovaReminderReceiver.isForegroundMarkerFresh
     * is the Java mirror; the two must agree on every input.
     */
    fun isAppForeground(markerEpochMs: Long, nowMs: Long): Boolean =
        markerEpochMs > 0L && nowMs >= markerEpochMs &&
            nowMs - markerEpochMs <= FOREGROUND_MARKER_TTL_MS

    /** Stable per-chat notification id: successive replies for
     *  one chat REPLACE, never stack (spec §3.1). */
    fun notificationId(chatId: String): Int = 4300 + (chatId.hashCode() and 0x3FFF)

    // ---------- pure decision layer (Android-free, fixture-driven) ----------

    sealed class ReplyRoute {
        data class Route(val chatId: String, val text: String) : ReplyRoute()
        data class Reject(val reason: String) : ReplyRoute()
    }

    /**
     * Would a turn reply for [chatId] post right now? Pure.
     * [textBlank] is the reply text's blankness, passed in so
     * this stays Android- and store-free. vc83: [appForeground]
     * REPLACES the same-chat test as the posting gate (owner
     * law: app open on ANY screen suppresses). vc87 UNION
     * RULING (recorded in the vc87 fence): vc73's original
     * foregroundChatId five-arg overload is restored BELOW as
     * a pure truth-table function because vc80's settings
     * fixture pins that table unchanged; the live posting
     * gate (postReplyNotification) calls only the
     * app-foreground overloads, so the semantic break vc83
     * chartered still holds on the shipped path.
     */
    // vc87 UNION: vc73's original five-arg truth table,
    // restored verbatim (see the ruling above).
    fun shouldPost(
        notificationsOn: Boolean,
        permissionGranted: Boolean,
        foregroundChatId: String?,
        chatId: String?,
        textBlank: Boolean
    ): Boolean = suppressionReason(notificationsOn, permissionGranted, foregroundChatId, chatId, textBlank) == null

    /** Why [shouldPost] said no, or null when it would post.
     *  The poster journals this verbatim — no silent drops. */
    fun suppressionReason(
        notificationsOn: Boolean,
        permissionGranted: Boolean,
        foregroundChatId: String?,
        chatId: String?,
        textBlank: Boolean
    ): String? = when {
        !notificationsOn -> "notifications-off"
        !permissionGranted -> "permission-denied"
        chatId.isNullOrEmpty() -> "no-chat"
        textBlank -> "blank-reply"
        foregroundChatId != null && foregroundChatId == chatId -> "foreground-same-chat"
        else -> null
    }

    fun shouldPost(
        notificationsOn: Boolean,
        permissionGranted: Boolean,
        appForeground: Boolean,
        chatId: String?,
        textBlank: Boolean
    ): Boolean = suppressionReason(notificationsOn, permissionGranted, appForeground, chatId, textBlank) == null

    /** Why [shouldPost] said no, or null when it would post.
     *  The poster journals this verbatim — no silent drops. */
    fun suppressionReason(
        notificationsOn: Boolean,
        permissionGranted: Boolean,
        appForeground: Boolean,
        chatId: String?,
        textBlank: Boolean
    ): String? = when {
        !notificationsOn -> "notifications-off"
        !permissionGranted -> "permission-denied"
        chatId.isNullOrEmpty() -> "no-chat"
        textBlank -> "blank-reply"
        appForeground -> "foreground-app"
        else -> null
    }

    /**
     * vc80 overload carrying the whole-app rule: when
     * [appForeground] is true (he is in the app on ANY screen)
     * the reply is suppressed with reason "app-foreground",
     * checked after the blank test and before the same-chat
     * test so the journal names the wider gate that closed.
     * The 5-arg forms above keep their exact vc60 truth table —
     * existing fixtures pin them unchanged.
     */
    fun shouldPost(
        notificationsOn: Boolean,
        permissionGranted: Boolean,
        foregroundChatId: String?,
        chatId: String?,
        textBlank: Boolean,
        appForeground: Boolean
    ): Boolean = suppressionReason(notificationsOn, permissionGranted, foregroundChatId, chatId, textBlank, appForeground) == null

    /** The 6-arg [suppressionReason]: see [shouldPost]. */
    fun suppressionReason(
        notificationsOn: Boolean,
        permissionGranted: Boolean,
        foregroundChatId: String?,
        chatId: String?,
        textBlank: Boolean,
        appForeground: Boolean
    ): String? = when {
        !notificationsOn -> "notifications-off"
        !permissionGranted -> "permission-denied"
        chatId.isNullOrEmpty() -> "no-chat"
        textBlank -> "blank-reply"
        appForeground -> "app-foreground"
        foregroundChatId != null && foregroundChatId == chatId -> "foreground-same-chat"
        else -> null
    }

    /**
     * Validate a shade reply before anything is written. Pure.
     * [extras] carries EXTRA_CHAT_ID / EXTRA_SCOPE (string map,
     * as the receiver extracts them); [sessionScope] is the live
     * session's account id. Fail-closed: a scope that cannot be
     * proven to be the session's own is a Reject.
     */
    fun replyRoute(extras: Map<String, String?>, replyText: String?, sessionScope: String?): ReplyRoute {
        if (replyText.isNullOrBlank()) return ReplyRoute.Reject("blank reply")
        val chatId = extras[EXTRA_CHAT_ID]
        if (chatId.isNullOrEmpty()) return ReplyRoute.Reject("missing chatId")
        val scope = extras[EXTRA_SCOPE] ?: ""
        val session = sessionScope ?: ""
        if (scope != session) return ReplyRoute.Reject("scope mismatch")
        return ReplyRoute.Route(chatId, replyText.trim())
    }

    // ---------- channel ----------

    fun ensureChannel(ctx: Context) {
        installAppForegroundTracking(ctx)
        if (Build.VERSION.SDK_INT < 26) return
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val ch = NotificationChannel(CHANNEL_ID, "Nova chat replies", NotificationManager.IMPORTANCE_HIGH)
            ch.description = "Nova's chat replies — reply from the notification; the conversation stays in the chat."
            nm.createNotificationChannel(ch)
        } catch (e: Exception) {
        }
    }

    // ---------- posting ----------

    private fun journal(stage: String, text: String) {
        try {
            NovaJournal.write("notify", stage, text)
        } catch (e: Exception) {
            // The journal must never take the poster down.
        }
    }

    private fun permissionGranted(ctx: Context): Boolean {
        // vc107 (target 28): at target <= 32 the POST_NOTIFICATIONS
        // runtime regime does not apply — read the platform's own
        // notification state. NovaNotify never asks; it only reads.
        if (ctx.applicationInfo.targetSdkVersion <= 32) {
            return try {
                (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager).areNotificationsEnabled()
            } catch (e: Exception) {
                false
            }
        }
        if (Build.VERSION.SDK_INT < 33) return true
        return try {
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } catch (e: Exception) {
            false
        }
    }

    private fun novaName(): String = try {
        if (NovaStore.isLoaded()) {
            NovaStore.settings().optString("novaName", "Nova").ifBlank { "Nova" }
        } else {
            "Nova"
        }
    } catch (e: Exception) {
        "Nova"
    }

    private fun capShade(text: String): String =
        if (text.length > MAX_SHADE_CHARS) text.substring(0, MAX_SHADE_CHARS) + "…" else text

    /**
     * The one shade construction. [includeReply] adds the
     * RemoteInput Reply action (turn replies only — acks and the
     * wasn't-sent update deliberately carry none, so a stale
     * shade can never offer a second send).
     */
    private fun postShade(
        ctx: Context, chatId: String, body: String, includeReply: Boolean,
        openBookCustomer: String? = null
    ) {
        ensureChannel(ctx)
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (nm == null) {
            journal("post-failed", "No NotificationManager — chat reply for chat $chatId could not be posted.")
            // BUILD 95: the unposted reply records its hit
            // on the notifications' own blocker.
            NovaBlockerLog.programHit(
                "notification-not-posted", "notify · chat reply", "no NotificationManager",
                "post the chat-reply notification", "the notification did not post"
            )
            return
        }
        val id = notificationId(chatId)
        val capped = capShade(body)

        val open = Intent(ctx, NovaMainActivity::class.java)
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        open.putExtra(EXTRA_OPEN_CHAT_ID, chatId)
        // vc129 §7.3: a book reminder's wake-turn post gains
        // the sibling book extra beside the chat extra; the
        // chat-open extra is carried exactly as before.
        if (!openBookCustomer.isNullOrEmpty()) {
            open.putExtra(EXTRA_OPEN_BOOK_CUSTOMER, openBookCustomer)
        }
        var contentFlags = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= 23) contentFlags = contentFlags or PendingIntent.FLAG_IMMUTABLE
        val contentPI = PendingIntent.getActivity(ctx, id, open, contentFlags)

        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, CHANNEL_ID) else Notification.Builder(ctx)
        b.setContentTitle(novaName())
            .setContentText(capped)
            .setStyle(Notification.BigTextStyle().bigText(capped))
            .setSmallIcon(notifySmallIcon(ctx))
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(contentPI)

        if (includeReply) {
            val replyIntent = Intent(ACTION_REPLY)
            replyIntent.setClass(ctx, NovaChatReplyReceiver::class.java)
            replyIntent.putExtra(EXTRA_CHAT_ID, chatId)
            replyIntent.putExtra(EXTRA_SCOPE, try { NovaStore.accountScope } catch (e: Exception) { "" })
            replyIntent.putExtra(EXTRA_NOTIF_ID, id)
            // FLAG_MUTABLE is REQUIRED here (API 31+): RemoteInput
            // results are filled into this PendingIntent by the
            // system, and an immutable one throws. This breaks the
            // tree's all-FLAG_IMMUTABLE pattern on purpose — the
            // content intent above keeps FLAG_IMMUTABLE, which is
            // correct there (spec §3.2).
            val replyFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            val replyPI = PendingIntent.getBroadcast(ctx, id, replyIntent, replyFlags)
            val remoteInput = RemoteInput.Builder(KEY_REPLY).setLabel("Reply to Nova").build()
            val action = Notification.Action.Builder(0, "Reply", replyPI)
                .addRemoteInput(remoteInput)
                .build()
            b.addAction(action)
        }
        nm.notify(id, b.build())
    }

    /**
     * Post her finished turn's reply for [chatId] (the settle
     * block's call, spec §3.3). Every gate is re-checked here via
     * [shouldPost]; posts AND suppressions are journalled.
     *
     * vc129 §7.3: [source] / [sourceRef] are the fired
     * reminder's provenance when this post is a reminder
     * wake turn's post (the reminder record's fields, as
     * the creation path stored them). When they name a
     * book reminder, [openBookCustomerFor] parses the
     * customer id and the post gains the
     * [EXTRA_OPEN_BOOK_CUSTOMER] sibling extra. Ordinary
     * turn replies pass neither (the defaults) and post
     * exactly as before.
     */
    @JvmOverloads
    fun postTurnReply(
        ctx: Context, chatId: String, novaText: String,
        source: String? = null, sourceRef: String? = null
    ) {
        val appCtx = ctx.applicationContext ?: ctx
        installAppForegroundTracking(appCtx)
        val loaded = try { NovaStore.isLoaded() } catch (e: Exception) { false }
        if (!loaded) {
            journal("suppressed", "Chat reply not posted for chat $chatId: store-not-loaded (no account scope is open).")
            return
        }
        val notificationsOn = try {
            NovaStore.settings().optBoolean("notifications", true)
        } catch (e: Exception) {
            false
        }
        val reason = suppressionReason(
            notificationsOn,
            permissionGranted(appCtx),
            foregroundChatId,
            chatId,
            novaText.isBlank(),
            appForeground
        )
        if (reason != null) {
            journal("suppressed", "Chat reply not posted for chat $chatId: $reason.")
            return
        }
        try {
            postShade(
                appCtx, chatId, novaText, includeReply = true,
                openBookCustomer = openBookCustomerFor(source, sourceRef)
            )
            journal("posted", "Chat reply posted for chat $chatId (notification ${notificationId(chatId)}).")
        } catch (e: Exception) {
            journal("post-failed", "Chat reply post failed for chat $chatId: ${e.message}")
        }
    }

    /** Immediate shade ack for a reply he sent from the shade:
     *  same id, no reply action, body "You: <text>" (§3.4.5).
     *  vc83 item 1: the ack is an UPDATE, not a new alert, but
     *  it still calls nm.notify — so while he is in the app it
     *  takes the gate in cancel form (the shade entry goes
     *  away instead of being refreshed). Nothing is lost: his
     *  reply is already a message in the thread by the time
     *  the funnel posts this ack. */
    /** The Settings notifications toggle, read the same way
     *  postTurnReply reads it (vc88: every posting path in
     *  this object honours it, not just postTurnReply). Public
     *  since vc88 Change 21: the pending-card wiring site
     *  (NovaMainActivity's NovaPendingRequests consumer) consults
     *  this same read for its shouldNotify gate. */
    fun notificationsOn(): Boolean = try {
        NovaStore.settings().optBoolean("notifications", true)
    } catch (e: Exception) {
        false
    }

    fun postReplyAck(ctx: Context, chatId: String, replyText: String) {
        if (chatId.isEmpty() || replyText.isBlank()) return
        val appCtx = ctx.applicationContext ?: ctx
        if (appForeground) {
            cancel(appCtx, chatId)
            journal("suppressed", "Reply ack not posted for chat $chatId: foreground-app.")
            return
        }
        // vc88 relays fix (Change 4b): the toggle binds the
        // ack too — same cancel form as the foreground gate.
        if (!notificationsOn()) {
            cancel(appCtx, chatId)
            journal("suppressed", "Reply ack not posted for chat $chatId: notifications-off.")
            return
        }
        try {
            postShade(appCtx, chatId, "You: $replyText", includeReply = false)
            journal("ack", "Shade reply acknowledged for chat $chatId.")
        } catch (e: Exception) {
            journal("post-failed", "Reply ack post failed for chat $chatId: ${e.message}")
        }
    }

    /** The seal failure update (§3.4.2): same id, no reply
     *  action, the wasn't-sent line. Never writes to any store.
     *  vc83 item 1: same gate in cancel form as the ack; when
     *  he is in the app, the wasn't-sent FACT is carried
     *  in-app as a thread note instead (best-effort — the
     *  journal already holds the fact either way). */
    fun postWasntSent(ctx: Context, chatId: String) {
        if (chatId.isEmpty()) return
        val appCtx = ctx.applicationContext ?: ctx
        if (appForeground) {
            cancel(appCtx, chatId)
            journal("suppressed", "Wasn't-sent update not posted for chat $chatId: foreground-app.")
            try {
                NovaChat.surfaceNote(WASNT_SENT_TEXT)
            } catch (e: Exception) {
            }
            return
        }
        // vc88 relays fix (Change 4b): the toggle binds this
        // update too — cancel form, and the fact still lands
        // in the thread as a note, exactly as in-app.
        if (!notificationsOn()) {
            cancel(appCtx, chatId)
            journal("suppressed", "Wasn't-sent update not posted for chat $chatId: notifications-off.")
            try {
                NovaChat.surfaceNote(WASNT_SENT_TEXT)
            } catch (e: Exception) {
            }
            return
        }
        try {
            postShade(appCtx, chatId, WASNT_SENT_TEXT, includeReply = false)
        } catch (e: Exception) {
            journal("post-failed", "Wasn't-sent update failed for chat $chatId: ${e.message}")
        }
    }

    // ---------- vc88 Change 21: the card-waiting notification ----------

    /** The card-waiting notification's OWN fixed id — never a
     *  chat id (4300+hash) and never the presence/work ids:
     *  successive waiting cards REPLACE this one entry, and
     *  the registry emptying cancels exactly it. */
    const val PENDING_REQUEST_ID = 4401

    /**
     * Post the "a card is waiting" shade entry (Change 21):
     * a card became pending while he is NOT in the app. The
     * caller (NovaMainActivity's NovaPendingRequests consumer)
     * has already passed the gate — NovaPendingRequests
     * .shouldNotify(count, markerFresh, notificationsOn) —
     * this poster only builds the entry, in postShade's
     * builder idiom, on the same nova_chat channel, with a
     * content intent that opens NovaMainActivity (the tap
     * lands on the face; the review icon and the in-thread
     * card take it from there). No reply action: a card is
     * answered on its card, never from the shade.
     */
    fun postPendingRequest(ctx: Context, label: String) {
        val appCtx = ctx.applicationContext ?: ctx
        ensureChannel(appCtx)
        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (nm == null) {
            journal("post-failed", "No NotificationManager — the pending-request notice could not be posted.")
            // BUILD 95: the unposted notice records its hit
            // on the notifications' own blocker.
            NovaBlockerLog.programHit(
                "notification-not-posted", "notify · request waiting", "no NotificationManager",
                "post the pending-request notice", "the notification did not post"
            )
            return
        }
        val open = Intent(appCtx, NovaMainActivity::class.java)
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        var contentFlags = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= 23) contentFlags = contentFlags or PendingIntent.FLAG_IMMUTABLE
        val contentPI = PendingIntent.getActivity(appCtx, PENDING_REQUEST_ID, open, contentFlags)
        val body = "$label is waiting for your reply in the chat."
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(appCtx, CHANNEL_ID) else Notification.Builder(appCtx)
        b.setContentTitle("Nova is waiting on you")
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setSmallIcon(notifySmallIcon(appCtx))
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(contentPI)
        try {
            nm.notify(PENDING_REQUEST_ID, b.build())
            journal("pending-request", "Pending-request notice posted (notification $PENDING_REQUEST_ID): $label.")
        } catch (e: Exception) {
            journal("post-failed", "Card-waiting post failed: ${e.message}")
            // BUILD 95: the failed post records its hit on
            // the notifications' own blocker.
            NovaBlockerLog.programHit(
                "notification-not-posted", "notify · request waiting", e.message ?: e.javaClass.simpleName,
                "post the pending-request notice", "the notification did not post"
            )
        }
    }

    /** Take the card-waiting entry down (the registry emptied). */
    fun cancelPendingRequest(ctx: Context) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.cancel(PENDING_REQUEST_ID)
        } catch (e: Exception) {
        }
    }

    fun cancel(ctx: Context, chatId: String) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.cancel(notificationId(chatId))
        } catch (e: Exception) {
        }
    }

    fun cancelAll(ctx: Context) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.cancelAll()
        } catch (e: Exception) {
        }
    }

    /**
     * vc83 item 1, the entry sweep: when he comes INTO the
     * app, Nova's already-posted shade entries (chat replies
     * + reminders) come down — the law holds in both
     * directions: nothing new posts while he's in, and
     * anything posted in a pause-gap disappears when he
     * returns. This is cancelAll by another name ON PURPOSE:
     * the platform keeps the one entry this must never be
     * read as removing — the `nova_work` foreground-service
     * notification is platform-held for the service's life
     * and cancelAll cannot dismiss it (the named FGS
     * exception, vc83 fence).
     */
    fun cancelAllNonFgs(ctx: Context) {
        cancelAll(ctx)
    }

    // ---------- the reply funnel (spec §3.4) ----------

    /**
     * The deepest host-reachable seam of the funnel: store and
     * chat already initialised, no Context / accounts registry /
     * FGS / NotificationManager involved. Validates the route
     * (fail-closed on scope), checks the LOADED store is the
     * session's own partition, switches to the target chat if
     * needed, then enters through the one door —
     * `NovaChat.sendUser`, never a direct append, so intake,
     * the account seal inside sendUser, queueing and
     * title-minting all apply. Returns true only when a
     * kind="user" message with the reply text is actually
     * stored in the TARGET chat afterwards.
     */
    fun deliverReplyToLoadedStore(chatId: String, scope: String, text: String, sessionScope: String): Boolean {
        val route = replyRoute(
            mapOf(EXTRA_CHAT_ID to chatId, EXTRA_SCOPE to scope),
            text,
            sessionScope
        )
        if (route is ReplyRoute.Reject) {
            journal("reply-rejected", "Shade reply rejected (${route.reason}); nothing was written.")
            return false
        }
        val r = route as ReplyRoute.Route
        val loadedScope = try {
            if (!NovaStore.isLoaded()) return false
            NovaStore.accountScope
        } catch (e: Exception) {
            return false
        }
        if (loadedScope != sessionScope) {
            journal(
                "reply-rejected",
                "Shade reply rejected (loaded store scope does not match the session scope); nothing was written."
            )
            return false
        }
        val target = try { NovaChat.chatById(r.chatId) } catch (e: Exception) { null } ?: run {
            journal("reply-rejected", "Shade reply rejected (unknown chat ${r.chatId}); nothing was written.")
            return false
        }
        try {
            val activeId = NovaStore.store().optString("activeChatId", "")
            if (activeId != r.chatId) NovaChat.switchChat(r.chatId)
        } catch (e: Exception) {
            return false
        }
        try {
            NovaChat.sendUser(r.text)
        } catch (e: Exception) {
            // sendUser appends synchronously before any turn
            // machinery runs; a throw past the append is checked
            // by the landing verification below, not assumed.
            journal("reply-send-threw", "sendUser threw for a shade reply to chat ${r.chatId}: ${e.message}")
        }
        // Verify the landing — never claim a delivery the store
        // does not show.
        return try {
            val msgs = target.optJSONArray("messages") ?: return false
            var landed = false
            for (i in 0 until msgs.length()) {
                val m = msgs.optJSONObject(i) ?: continue
                if (m.optString("kind") == "user" && m.optString("text") == r.text) {
                    landed = true
                    break
                }
            }
            landed
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Full device funnel (§3.4), called by NovaChatReplyReceiver
     * (on its goAsync thread). Order: account seal (fail-closed)
     * → route validation → cold self-init → switch to the
     * notification's chat → immediate shade ack → FGS handoff to
     * NovaWorkService.startChatReply, which calls sendUser and
     * posts the next answer when the turn settles. If the FGS
     * start is refused, falls back to a direct sendUser here and
     * journals that the process-life guarantee was refused.
     * Returns true when the reply was handed off or sent.
     */
    fun deliverReply(ctx: Context, chatId: String, scope: String, text: String): Boolean {
        val appCtx = ctx.applicationContext ?: ctx

        // Account seal, fail-closed (§3.4.2): gate UNLOCKED and
        // the broadcast's scope IS the live session, or nothing
        // is written into any partition.
        val session = try {
            NovaAccounts.init(appCtx)
            if (NovaAccounts.gate() != NovaLoginLogic.Gate.UNLOCKED) "" else NovaAccounts.sessionId()
        } catch (e: Exception) {
            ""
        }
        if (session.isEmpty() || session != scope) {
            journal(
                "reply-sealed",
                "Shade reply wasn't sent: Nova is signed out or the account changed (account seal, fail-closed)."
            )
            postWasntSent(appCtx, chatId)
            return false
        }

        val route = replyRoute(
            mapOf(EXTRA_CHAT_ID to chatId, EXTRA_SCOPE to scope),
            text,
            session
        )
        if (route is ReplyRoute.Reject) {
            journal("reply-rejected", "Shade reply rejected (${route.reason}); nothing was written.")
            return false
        }
        val r = route as ReplyRoute.Route

        // Cold self-init (§3.4.3): the receiver cannot assume
        // the store is loaded or that appCtx was ever set.
        try {
            NovaChat.appCtx = appCtx
        } catch (e: Exception) {
        }
        try {
            if (!NovaStore.isLoaded()) NovaStore.initForAccount(appCtx.filesDir, session)
        } catch (e: Exception) {
            journal("reply-sealed", "Shade reply wasn't sent: the account store could not be loaded (fail-closed).")
            postWasntSent(appCtx, r.chatId)
            return false
        }
        if (try { NovaStore.accountScope } catch (e: Exception) { "" } != session) {
            journal("reply-sealed", "Shade reply wasn't sent: the loaded store is another account's (fail-closed).")
            postWasntSent(appCtx, r.chatId)
            return false
        }
        // The reply lands in the chat the notification belongs
        // to (§3.4.3); an unknown chat is a reject, never a
        // write into whatever chat happens to be active.
        val targetExists = try { NovaChat.chatById(r.chatId) != null } catch (e: Exception) { false }
        if (!targetExists) {
            journal("reply-rejected", "Shade reply rejected (unknown chat ${r.chatId}); nothing was written.")
            return false
        }
        try {
            if (NovaStore.store().optString("activeChatId", "") != r.chatId) NovaChat.switchChat(r.chatId)
        } catch (e: Exception) {
            journal("reply-rejected", "Shade reply could not switch to chat ${r.chatId}; nothing was written.")
            return false
        }

        // Immediate ack (§3.4.5): the shade itself shows the
        // reply landed before the turn even starts.
        postReplyAck(appCtx, r.chatId, r.text)

        // Process life (§3.4.4): hand the send to the FGS.
        val handed = try {
            NovaWorkService.startChatReply(appCtx, r.chatId, r.text)
        } catch (e: Exception) {
            false
        }
        if (handed) {
            journal("reply-handed-off", "Shade reply for chat ${r.chatId} handed to NovaWorkService.")
            return true
        }
        journal(
            "reply-fgs-refused",
            "NovaWorkService refused the shade-reply handoff for chat ${r.chatId}; falling back to a direct sendUser — the process-life guarantee was refused."
        )
        return deliverReplyToLoadedStore(r.chatId, scope, r.text, session)
    }
}
