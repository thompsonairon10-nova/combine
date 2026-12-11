package com.nova.agent;

import android.app.assist.AssistContent;
import android.app.assist.AssistStructure;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.voice.VoiceInteractionSession;
import android.service.voice.VoiceInteractionSessionService;

/**
 * v11.6 (default assistant): the session half of Nova's
 * VoiceInteractionService declaration.
 *
 * ASSIST FACE (owner order 2026-11-21 20:37 EST): the session
 * is now the working face the role promises, not only a door
 * into her chat. What an invocation does:
 *  - onShow brings Nova's chat forward (the shipped behaviour,
 *    unchanged — the native face, .NovaMainActivity).
 *  - When the invocation carries assist (SHOW_WITH_ASSIST in
 *    the show flags — the system's word that a screen is being
 *    handed over, under the owner's "Use screen and app data"
 *    switch), the session RECEIVES the payload: onHandleAssist
 *    (both the Bundle form and the API-30 AssistState form —
 *    each platform calls exactly one), onHandleScreenshot and
 *    onAssistStructureFailure all feed one assembly, and the
 *    assembled payload is handed to NovaAssistIntake, which
 *    reads it and lands it in her chat through the unified
 *    send path. The session itself decides nothing and keeps
 *    nothing.
 *  - A plain invocation (no assist in the flags) keeps the
 *    v11.6 behaviour exactly: chat forward, session finished,
 *    no note, no turn.
 *
 * Assembly timing: the first assist callback starts a short
 * grace window (700 ms) so a screenshot the system sends can
 * join the screen text in ONE delivery; a ceiling (2,500 ms
 * from onShow) dispatches whatever stands — including nothing
 * — so the owner's gesture can never hang on this session.
 * The session shows no UI of its own, finishes after its one
 * dispatch, and sets no voice-conversation latch (that latch
 * rises only from a genuine voice surface; this face has
 * none — her dictation lives in her chat, where the gesture
 * lands him).
 */
public class NovaVoiceSessionService extends VoiceInteractionSessionService {

    @Override
    public VoiceInteractionSession onNewSession(Bundle args) {
        return new Session(this);
    }

    static final class Session extends VoiceInteractionSession {
        private static final long GRACE_MS = 700;
        private static final long CEILING_MS = 2_500;

        private final Handler handler = new Handler(Looper.getMainLooper());

        private int showFlags;
        private boolean assistArrived;
        private boolean structureFailed;
        private boolean dispatched;
        private AssistStructure structure;
        private AssistContent content;
        private Bitmap screenshot;

        private final Runnable graceDispatch = new Runnable() {
            @Override
            public void run() {
                dispatch();
            }
        };
        private final Runnable ceilingDispatch = new Runnable() {
            @Override
            public void run() {
                dispatch();
            }
        };

        Session(Context context) {
            super(context);
        }

        @Override
        public void onShow(Bundle args, int startFlags) {
            super.onShow(args, startFlags);
            showFlags = startFlags;
            bringChatForward();
            if ((startFlags & SHOW_WITH_ASSIST) == 0) {
                // A plain assistant call: the v11.6 behaviour,
                // whole — chat forward, session done.
                dispatched = true;
                finish();
                return;
            }
            handler.postDelayed(ceilingDispatch, CEILING_MS);
        }

        @Override
        public void onHandleAssist(Bundle data, AssistStructure assistStructure, AssistContent assistContent) {
            try {
                onAssist(assistStructure, assistContent);
            } catch (Exception e) {
                structureFailed = true;
                dispatch();
            }
        }

        @Override
        public void onHandleAssist(AssistState state) {
            // The API-30+ form. Deliberately NOT a call to
            // super: the framework default would re-dispatch
            // into the Bundle form above, and one invocation
            // must assemble exactly once.
            try {
                if (state != null) {
                    onAssist(state.getAssistStructure(), state.getAssistContent());
                }
            } catch (Exception e) {
                structureFailed = true;
                dispatch();
            }
        }

        private void onAssist(AssistStructure assistStructure, AssistContent assistContent) {
            if (dispatched) return;
            structure = assistStructure;
            content = assistContent;
            assistArrived = true;
            handler.removeCallbacks(ceilingDispatch);
            handler.postDelayed(graceDispatch, GRACE_MS);
        }

        @Override
        public void onHandleScreenshot(Bitmap bitmap) {
            try {
                if (dispatched || bitmap == null) return;
                screenshot = bitmap;
                if (assistArrived) {
                    // The last expected piece: dispatch now
                    // instead of waiting out the grace window.
                    handler.removeCallbacks(graceDispatch);
                    dispatch();
                }
            } catch (Exception ignored) {
                // A screenshot that breaks is dropped, never
                // allowed to sink the screen text with it.
            }
        }

        @Override
        public void onAssistStructureFailure(Throwable failure) {
            structureFailed = true;
            if (!assistArrived) dispatch();
        }

        @Override
        public void onHide() {
            super.onHide();
            handler.removeCallbacksAndMessages(null);
        }

        /** The one dispatch: hand whatever stands to the
         *  intake door and end the session. Idempotent — every
         *  road (grace, ceiling, screenshot, failure) ends
         *  here exactly once. */
        private void dispatch() {
            if (dispatched) return;
            dispatched = true;
            handler.removeCallbacksAndMessages(null);
            try {
                int disabled = 0;
                try {
                    disabled = getUserDisabledShowContext();
                } catch (Exception ignored) {
                }
                NovaAssistIntake.INSTANCE.accept(
                    getContext(), structure, content, screenshot,
                    showFlags, disabled, structureFailed);
            } catch (Exception ignored) {
                // Nothing truthful to fall back to: if the
                // intake cannot even be reached, the session
                // still ends cleanly below rather than trapping
                // the gesture.
            }
            finish();
        }

        private void bringChatForward() {
            try {
                Intent i = new Intent(getContext(), NovaMainActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                getContext().startActivity(i);
            } catch (Exception ignored) {
                // If Nova's chat cannot be brought forward, the
                // session still ends cleanly rather than trapping
                // the gesture.
            }
        }
    }
}
