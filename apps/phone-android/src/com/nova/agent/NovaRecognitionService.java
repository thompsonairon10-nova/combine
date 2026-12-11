package com.nova.agent;

import android.content.Intent;
import android.os.RemoteException;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;

/**
 * v11.6 (default assistant): a framework-required component, NOT a
 * speech engine. The voice-interaction service info
 * (res/xml/voice_interaction_service.xml) must name a recognition
 * service, so this class exists to satisfy that requirement.
 *
 * Nova has no on-device speech recogniser in this service: any
 * start request is answered immediately with an honest
 * SpeechRecognizer.ERROR_CLIENT, and no recognition is ever claimed
 * or simulated. (Nova's dictation elsewhere in the app uses the
 * system's own speech UI, not this component.)
 */
public class NovaRecognitionService extends RecognitionService {

    @Override
    protected void onStartListening(Intent recognizerIntent, Callback listener) {
        if (listener == null) return;
        try {
            listener.error(SpeechRecognizer.ERROR_CLIENT);
        } catch (RemoteException ignored) {
            // The caller is gone; there is nothing else truthful to do.
        }
    }

    @Override
    protected void onStopListening(Callback listener) {
        // No listening ever starts (see onStartListening): no-op.
    }

    @Override
    protected void onCancel(Callback listener) {
        // No listening ever starts (see onStartListening): no-op.
    }
}
