package com.nova.agent;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.BitmapFactory;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import kotlin.Unit;
import kotlin.jvm.functions.Function2;

/**
 * v12 (leg 14 — background life, native leg): the foreground service
 * that lets Nova's page-owned job engine keep working while the app
 * is closed. This closes, natively, the v11.6 named conflict: queued
 * work could not proceed while Nova was closed because there was no
 * native background leg at all.
 *
 * What this service IS:
 *   - A specialUse foreground service (declared in the manifest with
 *     android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE explaining the
 *     subtype). specialUse is the honest type: Nova's queued work is
 *     general user-requested work (scheduled jobs, watches, catch-up),
 *     NOT dataSync — it is not a data-transfer/sync workload, and
 *     typing it dataSync to dodge the subtype property would
 *     mis-declare what it does. specialUse permits a user-initiated,
 *     user-visible foreground service for a use case the other types
 *     do not cover; it does NOT exempt Nova from Doze, app standby,
 *     or a maker's own background killer.
 *   - Always user-visible: startForeground() posts a persistent
 *     notification on the "nova_work" channel that names the current
 *     job. There is no silent mode — if this service runs, the user
 *     can see that it runs and what it says it is doing.
 *
 * What this service is NOT:
 *   - Not the job engine. The queue, the schedule and the journal live
 *     in the page (WebView) layer and its store. Native state here is
 *     deliberately minimal: a running flag + the current job label,
 *     both passed in on start. If the process dies, both are gone and
 *     that is fine — the page re-derives what was queued from its own
 *     store/journal and re-starts this service if the work is still
 *     wanted. Nothing about the work itself is stored here.
 *   - Not a survival guarantee. On Samsung (One UI sleep + the
 *     phantom-process killer) and other aggressive makers, Android
 *     and the maker can still stop this service; Battery =
 *     Unrestricted is part of the setup truth and only the user can
 *     grant it — the service never pretends otherwise. Whether the
 *     FGS actually survives Samsung's killer on the user's S23 is
 *     DEVICE-GATED and unproven until it is watched on the device.
 *
 * Start restrictions (Android 12+, enforced by the platform): a
 * foreground service generally cannot be started while the app is in
 * the background. The bridge starts this service from the page (app
 * in the foreground — always allowed). The catch-up path in
 * NovaReminderReceiver nudges it from an alarm broadcast and treats a
 * refusal as a refusal: it logs and reports nothing false.
 */
public class NovaWorkService extends Service {
    public static final String ACTION_START = "com.nova.agent.WORK_START";
    public static final String ACTION_STOP = "com.nova.agent.WORK_STOP";
    public static final String EXTRA_JOB_LABEL = "jobLabel";

    /* G11 (vc60/v15.2.3): the notification-reply leg. A reply
       typed into a chat notification's shade action is handed
       here by NovaNotify.deliverReply so the turn it starts
       lives under this foreground service instead of a bare
       broadcast process (spec §3.4.4 in
       work/investigate-notify.md). */
    public static final String ACTION_CHAT_REPLY = "com.nova.agent.WORK_CHAT_REPLY";
    public static final String EXTRA_CHAT_ID = "chatId";
    public static final String EXTRA_REPLY_TEXT = "replyText";

    /* vc76 (SCHEDULER build): the scheduled-job leg. A due job's
       alarm (NovaCronReceiver) hands its id here so the run lives
       under this foreground service: the store cold-inits under
       the account seal (NovaCron.ensureColdInit), the job's work
       runs as one ordinary turn in the job's own chat, and the
       result is delivered — into the chat always, onto the shade
       only when he is not in the app (his visibility rule). */
    public static final String ACTION_CRON_RUN = "com.nova.agent.WORK_CRON_RUN";
    public static final String EXTRA_CRON_ID = "cronId";

    /* vc102 (v15.5.15): the PC-link watch leg. NovaLink's
       ~30-minute inexact alarm chain (NovaLinkReceiver) hands
       a due connection check here so the check lives under
       this foreground service: NovaLink.checkNow runs on a
       worker thread (it cold-inits the store under the
       account seal itself) and the outcome lands in NovaStore
       for the Connection surface to render. */
    public static final String ACTION_LINK_CHECK = "com.nova.agent.WORK_LINK_CHECK";

    public static final String CHANNEL_ID = "nova_work";
    public static final int NOTIFICATION_ID = 4201;

    /** SharedPreferences file/key recording whether the page has the
     *  work service ENABLED (started and not since stopped). This is
     *  the one piece of native state that survives process death, and
     *  it is a plain flag: the catch-up receiver consults it to decide
     *  whether a wake should nudge the service. The job queue itself
     *  is never mirrored here. */
    public static final String PREFS = "nova_work_service";
    public static final String KEY_ENABLED = "enabled";

    /* vc88 Change 14 (owner 2026-11-18 14:39 EST): persistent
       presence. While presence is on, this service stays up as
       the presence service with an ongoing notification reading
       exactly PRESENCE_LABEL; tapping it opens the app (the
       buildNotification content intent). Presence is started
       only from the foreground (NovaMainActivity.onResume) —
       never from receivers or background paths. */
    public static final String PRESENCE_LABEL = "Nova is running in the background";
    public static final String KEY_PRESENCE = "presence";

    private static volatile boolean running = false;
    private static volatile String currentJobLabel = "";

    public static boolean isRunning() { return running; }
    public static String currentJobLabel() { return currentJobLabel; }

    /* vc206 (Section A1), restored by vc212 §DAEMON-BACK
       (reversing vc211 §I): the DAEMON body. This presence
       service IS the daemon's body — always-on while signed
       in, holding her scheduled jobs, the automation,
       reminders, the notifications watch, the sentinel /
       self-heal tick (the tick loop below drives
       NovaDaemon.tick on a real cadence), rollback
       autosaves and queued work while the app is closed.
       ensureDaemon is the (re)start leg: boot, every cron
       alarm and the app's own resume call it; it starts the
       presence service when the store is UNSEALED (signed
       in) and does nothing at all while sealed — A8: the
       signed-out store wire is not in this build, so signed
       out the daemon does not run and the store stays
       sealed exactly as shipped. Restarts are journaled. */
    public static boolean ensureDaemon(Context ctx) {
        try {
            if (!NovaCron.INSTANCE.ensureColdInit(ctx)) return false;
            if (running && isPresenceOn(ctx)) return true;
            boolean started = startPresence(ctx);
            try {
                NovaJournal.INSTANCE.write("daemon", "body-start",
                    started ? "Daemon body (re)started — presence service up while signed in."
                            : "Daemon body start refused by the platform; the next alarm or app open retries.");
            } catch (Exception ignored) { }
            return started;
        } catch (Exception e) {
            return false;
        }
    }

    private static volatile boolean daemonTickLoopOn = false;

    /** The daemon tick loop: while the presence body is up,
     *  drive NovaDaemon.tick every five minutes (the
     *  sentinel/self-heal cadence + supervision). One loop
     *  per process; it ends when the body stops. */
    private void startDaemonTickLoop() {
        if (daemonTickLoopOn) return;
        daemonTickLoopOn = true;
        final Context app = getApplicationContext();
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                while (daemonTickLoopOn && running) {
                    try { Thread.sleep(5 * 60 * 1000L); } catch (InterruptedException e) { break; }
                    if (!daemonTickLoopOn || !running) break;
                    try { NovaDaemon.INSTANCE.tick(app, "service"); } catch (Exception ignored) { }
                }
                daemonTickLoopOn = false;
            }
        }, "nova-daemon-tick");
        t.setDaemon(true);
        t.start();
    }

    public static boolean isEnabled(Context ctx) {
        try {
            SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            return p.getBoolean(KEY_ENABLED, false);
        } catch (Exception e) { return false; }
    }

    /* v12.8-LANE-D (E-4d, folds into I-1): this write uses commit(),
       not apply(), so its result is KNOWABLE, and a failure is logged
       with its cause — the flag must never silently desync from the
       service's real state, because the catch-up receiver trusts the
       STORED flag: on a failed write the stored value (named in the
       log line's consequence) is what a later wake will follow.
       Returns true only when the flag was durably written. The write
       is rare (start/stop only), so the synchronous commit costs
       nothing that matters. */
    public static boolean isPresenceOn(Context ctx) {
        try {
            SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            return p.getBoolean(KEY_PRESENCE, false);
        } catch (Exception e) { return false; }
    }

    public static boolean setPresenceOn(Context ctx, boolean on) {
        try {
            boolean ok = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
               .edit().putBoolean(KEY_PRESENCE, on).commit();
            if (!ok) {
                Log.e("NovaWork", "setPresenceOn(" + on + ") write was refused — the presence flag still holds its previous value.");
            }
            return ok;
        } catch (Exception e) {
            Log.e("NovaWork", "setPresenceOn(" + on + ") failed — the presence flag was NOT updated.", e);
            return false;
        }
    }

    private static boolean setEnabled(Context ctx, boolean enabled) {
        try {
            boolean ok = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
               .edit().putBoolean(KEY_ENABLED, enabled).commit();
            if (!ok) {
                Log.e("NovaWork", "setEnabled(" + enabled + ") write was refused — the enabled flag still holds its previous value, and the catch-up receiver will follow that stored value, not this call.");
            }
            return ok;
        } catch (Exception e) {
            Log.e("NovaWork", "setEnabled(" + enabled + ") failed — the enabled flag was NOT updated; the catch-up receiver will follow the previously stored value.", e);
            return false;
        }
    }

    /**
     * Start (or re-label) the work service. Returns true only when the
     * start request was handed to Android without a refusal — the
     * caller (NovaBridge) says exactly that and no more; whether the
     * service is still alive an hour later under a maker's killer is
     * not something a return value can know. From API 26 the service
     * is started with startForegroundService(), which obliges it to
     * call startForeground() promptly — onStartCommand does so first.
     */
    public static boolean start(Context ctx, String jobLabel) {
        try {
            Intent i = new Intent(ctx, NovaWorkService.class);
            i.setAction(ACTION_START);
            i.putExtra(EXTRA_JOB_LABEL, jobLabel == null ? "" : jobLabel);
            if (Build.VERSION.SDK_INT >= 26) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
            setEnabled(ctx, true);
            return true;
        } catch (Exception e) {
            Log.w("NovaWork", "work service start refused", e);
            return false;
        }
    }

    /**
     * vc88 Change 14: start (or re-label) the service as the
     * persistent presence service. Shaped exactly like start()
     * but with action ACTION_START and the presence label; sets
     * the persisted presence flag so job legs settle back to
     * presence instead of stopping (see settleAfterJob).
     */
    public static boolean startPresence(Context ctx) {
        try {
            Intent i = new Intent(ctx, NovaWorkService.class);
            i.setAction(ACTION_START);
            i.putExtra(EXTRA_JOB_LABEL, PRESENCE_LABEL);
            if (Build.VERSION.SDK_INT >= 26) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
            setEnabled(ctx, true);
            setPresenceOn(ctx, true);
            return true;
        } catch (Exception e) {
            Log.w("NovaWork", "presence service start refused", e);
            return false;
        }
    }

    /**
     * G11: hand a notification-shade reply to this service.
     * Shaped exactly like start(): returns true only when the
     * start request was handed to Android without a refusal —
     * the caller (NovaNotify.deliverReply) treats false as the
     * signal to run its journalled direct-send fallback, never
     * as a delivery. Notification actions are a user-interaction
     * FGS-start exemption on Android 12+, but a refusal is still
     * possible (maker policy) and is reported, not hidden.
     */
    public static boolean startChatReply(Context ctx, String chatId, String text) {
        try {
            Intent i = new Intent(ctx, NovaWorkService.class);
            i.setAction(ACTION_CHAT_REPLY);
            i.putExtra(EXTRA_CHAT_ID, chatId == null ? "" : chatId);
            i.putExtra(EXTRA_REPLY_TEXT, text == null ? "" : text);
            if (Build.VERSION.SDK_INT >= 26) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
            setEnabled(ctx, true);
            return true;
        } catch (Exception e) {
            Log.w("NovaWork", "chat-reply service start refused", e);
            return false;
        }
    }

    /**
     * vc76: hand a due scheduled job to this service. Shaped
     * exactly like startChatReply: true only when the start
     * request was handed to Android without a refusal — the
     * caller records a refusal as "start-refused", never as a run.
     */
    public static boolean startCronJob(Context ctx, String jobId) {
        try {
            Intent i = new Intent(ctx, NovaWorkService.class);
            i.setAction(ACTION_CRON_RUN);
            i.putExtra(EXTRA_CRON_ID, jobId == null ? "" : jobId);
            if (Build.VERSION.SDK_INT >= 26) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
            setEnabled(ctx, true);
            return true;
        } catch (Exception e) {
            Log.w("NovaWork", "cron-run service start refused", e);
            return false;
        }
    }

    /**
     * vc102: hand a due PC-link check to this service. Shaped
     * exactly like startCronJob: true only when the start
     * request was handed to Android without a refusal.
     */
    public static boolean startLinkCheck(Context ctx) {
        try {
            Intent i = new Intent(ctx, NovaWorkService.class);
            i.setAction(ACTION_LINK_CHECK);
            if (Build.VERSION.SDK_INT >= 26) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
            setEnabled(ctx, true);
            return true;
        } catch (Exception e) {
            Log.w("NovaWork", "link-check service start refused", e);
            return false;
        }
    }

    /** Stop the work service and clear the enabled flag. Returns
     *  false only if the stop request itself could not be issued. */
    public static boolean stop(Context ctx) {
        try {
            setEnabled(ctx, false);
            setPresenceOn(ctx, false);
            /* stopService on a service that is not running is a
               harmless no-op on a real device: the truthful claim is
               "after this call the service is stopped and the enabled
               flag is cleared", which the flag + the in-process
               statics below both honour. */
            ctx.stopService(new Intent(ctx, NovaWorkService.class));
            running = false;
            currentJobLabel = "";
            return true;
        } catch (Exception e) {
            Log.w("NovaWork", "work service stop failed", e);
            return false;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        // Always-track location (owner order 2026-12-13): ambient
        // fixes keep flowing while this service lives. Deferred to a
        // worker thread (2026-12-20): onCreate must return promptly so
        // onStartCommand can call startForeground() inside the system
        // window — a slow tracking init here contributed to
        // ForegroundServiceDidNotStartInTime kills on Android 17.
        try {
            new Thread(new Runnable() {
                @Override public void run() {
                    try { NovaLocation.startTracking(NovaWorkService.this); } catch (Exception ignored) { }
                }
            }, "nova-location-track").start();
        } catch (Exception ignored) { }
        ensureChannel(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        // vc206 (Section A1): any start while presence is on
        // arms the daemon tick loop.
        try { if (isPresenceOn(this)) startDaemonTickLoop(); } catch (Exception ignored) { }
        if (ACTION_STOP.equals(action)) {
            running = false;
            currentJobLabel = "";
            setEnabled(this, false);
            setPresenceOn(this, false);
            try { stopForeground(true); } catch (Exception ignored) { }
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_CHAT_REPLY.equals(action)) {
            /* G11 (§3.4.4): startForeground FIRST (the
               startForegroundService obligation), then the send
               runs on a worker thread — onStartCommand must
               return promptly and the turn can run for minutes.
               The send goes through NovaChat.sendUser, the one
               door — nothing else is called with the text. */
            final String chatId = intent == null ? "" : intent.getStringExtra(EXTRA_CHAT_ID);
            final String replyText = intent == null ? "" : intent.getStringExtra(EXTRA_REPLY_TEXT);
            currentJobLabel = "Answering your notification reply";
            running = true;
            setEnabled(this, true);
            startForegroundWithLabel(currentJobLabel);
            final int sid = startId;
            final Context appCtx = getApplicationContext();
            Thread worker = new Thread(new Runnable() {
                @Override
                public void run() {
                    runChatReply(appCtx, chatId, replyText == null ? "" : replyText);
                    settleAfterJob(sid);
                }
            }, "nova-chat-reply");
            worker.start();
            return START_NOT_STICKY;
        }
        if (ACTION_CRON_RUN.equals(action)) {
            /* vc76: same shape as the chat-reply leg —
               startForeground FIRST, then the run on a worker
               thread. The run can take minutes (it is a full
               chat turn); onStartCommand returns promptly. */
            final String jobId = intent == null ? "" : intent.getStringExtra(EXTRA_CRON_ID);
            currentJobLabel = "Running a scheduled job";
            running = true;
            setEnabled(this, true);
            startForegroundWithLabel(currentJobLabel);
            final int sid = startId;
            final Context appCtx = getApplicationContext();
            Thread worker = new Thread(new Runnable() {
                @Override
                public void run() {
                    runCronJob(appCtx, jobId == null ? "" : jobId);
                    settleAfterJob(sid);
                }
            }, "nova-cron-run");
            worker.start();
            return START_NOT_STICKY;
        }
        if (ACTION_LINK_CHECK.equals(action)) {
            /* vc102: same shape as the cron-run leg —
               startForeground FIRST, then the check on a worker
               thread. NovaLink.checkNow does the whole probe
               (resolve → /health → the authed door when paired)
               and persists + journals the outcome itself. */
            currentJobLabel = "Checking the PC connection";
            running = true;
            setEnabled(this, true);
            startForegroundWithLabel(currentJobLabel);
            final int sid = startId;
            final Context appCtx = getApplicationContext();
            Thread worker = new Thread(new Runnable() {
                @Override
                public void run() {
                    runLinkCheck(appCtx);
                    settleAfterJob(sid);
                }
            }, "nova-link-check-service");
            worker.start();
            return START_NOT_STICKY;
        }
        /* ACTION_START, or a sticky restart with a null intent after
           process death: the label is whatever this start carried —
           on a bare restart it is the generic label, because the real
           queue lives in the page's store and native state keeps no
           copy to resurrect. */
        String label = intent == null ? "" : intent.getStringExtra(EXTRA_JOB_LABEL);
        currentJobLabel = label == null ? "" : label;
        running = true;
        setEnabled(this, true);
        startForegroundWithLabel(currentJobLabel);
        /* v12.4 (T-NATIVE): the guest-era supervisor auto-start that
           rode this service's lifecycle is gone with its substrate —
           the supervisor is PARKED-NAMED (no native form ships),
           so there is no tree for this service to resurrect. */
        /* STICKY: if the maker or the system kills the process, a
           restart re-posts the visible notification with the generic
           label rather than vanishing silently; the page re-labels
           with the real job when it next runs. */
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        daemonTickLoopOn = false;
        currentJobLabel = "";
        // vc206 (Section A1): a destroyed body is journaled;
        // the restart legs are the standing ones — the next
        // cron alarm and the next app open call ensureDaemon,
        // and boot re-arms the alarms themselves.
        try {
            NovaJournal.INSTANCE.write("daemon", "body-stop",
                "Daemon body stopped (service destroyed). Restart legs: next cron alarm, next app open, next boot — each calls ensureDaemon while signed in.");
        } catch (Exception ignored) { }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    /**
     * G11 worker (§3.4.4): send the shade reply through the one
     * door (NovaChat.sendUser — nothing else receives the text),
     * wait for the turn to settle, then post her new answer on
     * the chat channel — or cancel the chat's notification
     * instead if the owner has meanwhile opened that very chat
     * (postTurnReply re-checks every gate anyway; the explicit
     * cancel clears the stale ack the shade is still showing).
     * The settle bound is the turn's own bound: poll every
     * 250 ms, 300 s cap.
     */
    private void runChatReply(Context ctx, String chatId, String text) {
        try {
            if (text == null || text.trim().isEmpty()) return;
            /* deliverReply already switched to the target chat
               in this same process; re-assert defensively so a
               re-delivered intent can never land in the wrong
               thread. */
            try {
                if (chatId != null && !chatId.isEmpty() && NovaChat.INSTANCE.chatById(chatId) != null) {
                    String activeId = NovaChat.INSTANCE.activeChat().optString("id", "");
                    if (!chatId.equals(activeId)) NovaChat.INSTANCE.switchChat(chatId);
                }
            } catch (Exception ignored) { }
            long sentAt = System.currentTimeMillis();
            NovaChat.INSTANCE.sendUserQueued(text, false);
            /* sendUser spawns the turn thread itself, so busy
               may not be visible on the very first poll: a short
               start grace (3 s) before the settle poll, so an
               instantly-observed idle is not mistaken for a
               finished turn. A locally-routed reply never raises
               busy at all — the grace simply lapses and the
               settle poll exits at once, which is correct. */
            long startDeadline = System.currentTimeMillis() + 3000L;
            while (System.currentTimeMillis() < startDeadline) {
                if (NovaChat.INSTANCE.getBusy() || NovaChat.INSTANCE.getQueuedText() != null) break;
                try { Thread.sleep(100L); } catch (InterruptedException ie) { return; }
            }
            long deadline = System.currentTimeMillis() + 300000L;
            while (System.currentTimeMillis() < deadline) {
                if (!NovaChat.INSTANCE.getBusy() && NovaChat.INSTANCE.getQueuedText() == null) break;
                try { Thread.sleep(250L); } catch (InterruptedException ie) { break; }
            }
            if (chatId != null && (chatId.equals(NovaNotify.INSTANCE.getForegroundChatId())
                    || NovaNotify.INSTANCE.getAppForeground())) {
                NovaNotify.INSTANCE.cancel(ctx, chatId);
                return;
            }
            String answer = lastNovaText(chatId, sentAt);
            if (answer != null && !answer.trim().isEmpty()) {
                NovaNotify.INSTANCE.postTurnReply(ctx, chatId, answer);
            }
        } catch (Exception e) {
            Log.e("NovaWork", "chat-reply run failed", e);
        }
    }

    /**
     * vc76 worker: run one due scheduled job end-to-end.
     * Cold-init under the account seal (signed out = the run does
     * not happen and nothing is claimed); the job's work runs as
     * ONE ordinary turn (NovaChat.sendUser — the one door; her
     * approval modes apply inside the turn exactly as if he had
     * typed it, and an ask-mode hold parks the turn's action, it
     * never silently passes — vc88 SUPERSESSION, owner order
     * 2026-11-18 13:57 EST: for the two actions the job itself
     * specifies, a send and a call, the owner-authored scope in
     * NovaGate stands for this turn: his authorship of the job
     * is the authorization, no fresh ask; every other cap, every
     * 'never' mode, and the GUARD hooks bind exactly as before);
     * the outcome is written back by
     * NovaCron.finishRun (status + hook firing) and delivered:
     * into the job's chat always, onto the shade only when he is
     * not in the app, and even then a delivery-guard hook (quiet
     * hours) can hold the shade post — the result still lands in
     * chat and the hold is journalled and reported.
     */
    private void runCronJob(Context ctx, String jobId) {
        String jobName = "";
        try {
            if (jobId == null || jobId.isEmpty()) return;
            if (!NovaCron.INSTANCE.ensureColdInit(ctx)) return;
            JSONObject job = NovaCron.INSTANCE.jobById(jobId);
            if (job == null) return;
            jobName = job.optString("name", "job");
            String task = job.optString("task", "");
            /* vc88 watch case: the previous report is captured
               BEFORE this run — finishRun overwrites lastResult
               with the new answer before the delivery leg reads
               anything. */
            boolean watchJob = job.optBoolean("watch", false);
            String prevResult = job.optString("lastResult", "");
            String chatId = job.optString("deliverChatId", "");
            job.put("lastStatus", "running");
            NovaStore.INSTANCE.saveNow();
            NovaSteps.INSTANCE.emit("job", "⏰", "Running scheduled job: " + jobName, task,
                    "I'm running your scheduled job " + jobName + " now.", "Running your scheduled job");
            try {
                if (chatId != null && !chatId.isEmpty() && NovaChat.INSTANCE.chatById(chatId) != null) {
                    String activeId = NovaChat.INSTANCE.activeChat().optString("id", "");
                    if (!chatId.equals(activeId)) NovaChat.INSTANCE.switchChat(chatId);
                } else {
                    chatId = NovaChat.INSTANCE.activeChat().optString("id", "");
                }
            } catch (Exception ignored) { }
            long sentAt = System.currentTimeMillis();
            // vc111 wiring fix (2026-11-20, F1): appendMessage gained a 4th
            // chatId parameter in vc111; Java sees no Kotlin defaults, so the
            // shipped 3-arg call no longer compiles. Passing null preserves
            // the shipped behaviour exactly (null resolves the active chat,
            // which the switch just above has already made this job's chat).
            NovaChat.INSTANCE.appendMessage("job", "⏰ Scheduled job “" + jobName + "” — running now: " + task, (JSONObject) null, (String) null);
            /* vc88 (owner order 2026-11-18 13:57 EST — Change 7
               named cases A + B): this run is an owner-authored
               job executing. For the length of its turn, the
               authored scope stands in NovaGate: a send or a
               call the job itself specifies needs no fresh
               confirmation — his authorship of the job is the
               authorization. GUARD hooks already ran upstream
               (NovaCron.onAlarmFired) and are untouched; a
               standing 'never' mode still denies. The scope is
               cleared in the finally, whatever the turn does. */
            NovaGate.INSTANCE.beginAuthoredJobRun(jobId);
            NovaJournal.INSTANCE.write("cron", "job-authored-scope",
                    "Job “" + jobName + "” runs under the owner's authored scope: sends/calls the job specifies carry his authorship (no fresh ask); guard hooks and 'never' modes still bind.");
            try {
                NovaCron.INSTANCE.setSuppressNoticeDrain(true);
                try {
                    String runText = "Scheduled job “" + jobName + "”: " + task;
                    if (watchJob && !prevResult.trim().isEmpty()) {
                        /* The turn can only judge change against
                           the last report if it can see it. The
                           agreed unchanged signal is an answer
                           opening with "No change" (or repeating
                           the last report) — the delivery leg
                           below suppresses the shade post for it. */
                        runText += "\n(This is a watch job — report only on change. Its last report was: “" + prevResult + "”. If nothing has changed since, answer in one line beginning “No change” and nothing more.)";
                    }
                    NovaChat.INSTANCE.sendUserQueued(runText, true);
                } finally {
                    NovaCron.INSTANCE.setSuppressNoticeDrain(false);
                }
                /* Settle poll, same bounds as the chat-reply leg:
                   3 s start grace, then 250 ms polls to a 300 s cap. */
                long startDeadline = System.currentTimeMillis() + 3000L;
                while (System.currentTimeMillis() < startDeadline) {
                    if (NovaChat.INSTANCE.getBusy() || NovaChat.INSTANCE.getQueuedText() != null) break;
                    try { Thread.sleep(100L); } catch (InterruptedException ie) { return; }
                }
                long deadline = System.currentTimeMillis() + 300000L;
                while (System.currentTimeMillis() < deadline) {
                    if (!NovaChat.INSTANCE.getBusy() && NovaChat.INSTANCE.getQueuedText() == null) break;
                    try { Thread.sleep(250L); } catch (InterruptedException ie) { break; }
                }
            } finally {
                NovaGate.INSTANCE.endAuthoredJobRun(jobId);
            }
            String answer = lastNovaText(chatId, sentAt);
            boolean ok = answer != null && !answer.trim().isEmpty();
            NovaCron.INSTANCE.finishRun(ctx, jobId, ok,
                    ok ? answer : "The turn produced no reply (no brain answered).");
            if (!ok) return;
            if (watchJob && NovaCron.INSTANCE.isUnchangedAnswer(prevResult, answer)) {
                /* vc88 watch case: nothing changed — the run
                   is on the record in chat, but no shade alert
                   posts. Only the alert is suppressed, never
                   the record. */
                NovaJournal.INSTANCE.write("cron", "watch-no-change",
                        "Watch job “" + jobName + "” ran; nothing changed since its last report, so no alert was posted. The run is in its chat.");
                return;
            }
            String fg = NovaNotify.INSTANCE.getForegroundChatId();
            if (fg != null) return; // he is in the app — the chat is the delivery
            NovaCron.GuardDecision g = NovaCron.INSTANCE.guardCheck(System.currentTimeMillis(), true);
            if (g.getKind() == NovaCron.GuardKind.HOLD_UNTIL || g.getKind() == NovaCron.GuardKind.STOP) {
                NovaJournal.INSTANCE.write("cron", "delivery-held",
                        "Job “" + jobName + "” finished; its notification is held by the hook “" + g.getHookName() + "”. The result is in its chat.");
                NovaCron.INSTANCE.queuePending("🔕 “" + jobName + "” finished while your hook “" + g.getHookName() + "” holds notifications — the result is in its chat.");
                return;
            }
            NovaNotify.INSTANCE.postTurnReply(ctx, chatId, "⏰ " + jobName + ": " + answer);
        } catch (Exception e) {
            Log.e("NovaWork", "cron run failed", e);
            try {
                NovaCron.INSTANCE.finishRun(ctx, jobId, false, "The run hit an error: " + e.getMessage());
            } catch (Exception ignored) { }
        }
    }

    /**
     * vc102 worker: run one PC-link check end-to-end.
     * NovaLink.checkNow is asynchronous (it works on its own
     * thread), so this worker waits on its done callback —
     * bounded at 90 s, well past the check's own 10 s stage
     * timeouts — keeping the check under this foreground
     * service for its whole run, like the cron leg's settle
     * poll keeps a job run under it. The outcome itself is
     * persisted and journalled by NovaLink; nothing about the
     * result is mirrored here.
     */
    private void runLinkCheck(Context ctx) {
        try {
            final CountDownLatch latch = new CountDownLatch(1);
            NovaLink.INSTANCE.checkNow(ctx, new Function2<Boolean, String, Unit>() {
                @Override
                public Unit invoke(Boolean ok, String result) {
                    latch.countDown();
                    return Unit.INSTANCE;
                }
            });
            latch.await(90, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.e("NovaWork", "link check failed", e);
        }
    }

    /** Her newest stored reply in [chatId] at/after the send
     *  (2 s clock-skew allowance), or null when the turn stored
     *  none — an older answer is never re-posted as the new one. */
    private static String lastNovaText(String chatId, long sinceMs) {
        try {
            JSONObject chat = (chatId == null || chatId.isEmpty())
                    ? NovaChat.INSTANCE.activeChat()
                    : NovaChat.INSTANCE.chatById(chatId);
            if (chat == null) return null;
            JSONArray msgs = chat.optJSONArray("messages");
            if (msgs == null) return null;
            for (int i = msgs.length() - 1; i >= 0; i--) {
                JSONObject m = msgs.optJSONObject(i);
                if (m == null) continue;
                if (!"nova".equals(m.optString("kind"))) continue;
                if (m.optLong("ts", 0L) < sinceMs - 2000L) return null;
                return m.optString("text", "");
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * vc88 Change 14 settle step for job legs (chat-reply and
     * cron-run completions): if presence is on, re-post the
     * foreground notification with the presence label and do
     * NOT stopSelf for that job leg — the service lives on as
     * the presence service; if presence is off, keep the
     * pre-presence behaviour exactly (stopSelf(sid)).
     */
    private void settleAfterJob(int sid) {
        if (isPresenceOn(getApplicationContext())) {
            currentJobLabel = PRESENCE_LABEL;
            startForegroundWithLabel(PRESENCE_LABEL);
        } else {
            stopSelf(sid);
        }
    }

    private void startForegroundWithLabel(String label) {
        Notification n = buildNotification(this, label);
        // 2026-12-20 (Android 17 / SDK 37, targetSdk 28): the typed
        // call below threw SecurityException ("requires
        // android.permission.FOREGROUND_SERVICE") despite the
        // permission being declared and granted, the catch swallowed
        // it, and the system then killed the process with
        // ForegroundServiceDidNotStartInTimeException — crash-looping
        // the daemon body and taking NovaLink down with it. Apps
        // targeting < 34 take the legacy two-arg form (the manifest
        // type still applies); target >= 34 keeps the typed form.
        // Either way, a failure retries once with the other form
        // instead of leaving the service un-foregrounded.
        boolean typed = Build.VERSION.SDK_INT >= 34
                && getApplicationInfo().targetSdkVersion >= 34;
        try {
            if (typed) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFICATION_ID, n);
            }
        } catch (Exception e) {
            Log.w("NovaWork", "startForeground primary form failed, retrying legacy form", e);
            try {
                startForeground(NOTIFICATION_ID, n);
            } catch (Exception fallback) {
                Log.e("NovaWork", "startForeground failed", fallback);
                running = false;
            }
        }
    }

    static void ensureChannel(Context ctx) {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Nova background work", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Shown while Nova is running queued work in the background");
            nm.createNotificationChannel(ch);
        } catch (Exception ignored) { }
    }

    static Notification buildNotification(Context ctx, String label) {
        ensureChannel(ctx);
        Intent open = new Intent(Intent.ACTION_MAIN);
        open.setClassName(ctx.getPackageName(), "com.nova.agent.NovaMainActivity");
        open.addCategory(Intent.CATEGORY_LAUNCHER);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        int pflags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) pflags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent content = PendingIntent.getActivity(ctx, 0, open, pflags);
        Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
                ? new Notification.Builder(ctx, CHANNEL_ID)
                : new Notification.Builder(ctx);
        boolean presence = PRESENCE_LABEL.equals(label);
        String text = presence
                ? PRESENCE_LABEL
                : (label == null || label.trim().isEmpty())
                ? "Running queued work"
                : label;
        String title = presence ? "Nova" : "Nova is working in the background";
        b.setContentTitle(title)
         .setContentText(text)
         .setSmallIcon(ctx.getResources().getIdentifier("ic_nova_notify", "drawable", ctx.getPackageName()))
         .setOngoing(true)
         .setContentIntent(content);
        return b.build();
    }
}
