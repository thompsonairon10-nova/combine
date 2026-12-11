package com.nova.agent;

import android.service.voice.VoiceInteractionService;

/**
 * v11.6 (default assistant, user order 2026-11-12): the framework
 * component that makes Nova ELIGIBLE for the assistant role
 * (RoleManager.ROLE_ASSISTANT). Without a declared
 * VoiceInteractionService an app cannot even appear in Android's
 * assistant picker — Nova could not in v11.5 or earlier.
 *
 * Minimal real implementation: the framework binds this service when
 * Nova holds the role; all session work lives in
 * NovaVoiceSessionService. Holding the role is NEVER self-granted —
 * the only path is the system's own dialog, requested through
 * NovaBridge.requestAssistantRole() (createRequestRoleIntent).
 */
public class NovaVoiceInteractionService extends VoiceInteractionService {

    @Override
    public void onReady() {
        super.onReady();
        // Nothing to prepare: Nova has no always-on hotword or voice
        // pipeline to warm up, and this method claims none.
    }
}
