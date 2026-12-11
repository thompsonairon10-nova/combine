package com.nova.agent;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.List;

/**
 * MainActivity — the legacy component name, kept ONLY as a no-face
 * redirect trampoline (vc69 T9, UI review Finding 6.1).
 *
 * History: this activity once hosted the retired WebView face
 * (assets/index.html). The native rebuild made .NovaMainActivity
 * the launcher face, and the panel seat-3 B1 gate (2026-11-16)
 * stopped this activity building any surface: every entry passed
 * gateEntry and finished. vc69 completes that removal — the dead
 * WebView body that sat unreachable behind the gate is DELETED, so
 * the retired face is unreachable as a rendered surface through
 * this door in the shipped file, not merely behind a runtime gate.
 *
 * What remains load-bearing, and why this component still exists:
 *  1. The manifest's BROWSABLE filter for
 *     com.nova.agent:/oauth2redirect (Workspace OAuth door 2 +
 *     legacy intake). A browser redirect lands here; gateEntry
 *     parses it with OAuthRedirect and hands the result to the
 *     native face's bridge host (NovaBridgeHost postbox). Any
 *     other entry bounces to .NovaMainActivity, whose account
 *     gate decides what renders. This activity builds NOTHING.
 *  2. The ask-once permission utility (ALL_PERMISSIONS +
 *     requestAllPermissions), called by the native face
 *     (NovaMainActivity) and NovaBridge — carried code with
 *     live callers, unchanged. (NovaSettings, its third
 *     caller, is deleted with Settings, vc73 Amendment 13.)
 *  3. The ASSISTANT_ROLE_REQUEST / HEALTH_PERMISSIONS_REQUEST
 *     result codes, referenced by NovaBridge (the native face
 *     carries its own copies and handles its own results).
 *
 * vc73 note: the carried page asset (assets/index.html) no
 * longer ships — NovaMigration's localStorage fallback now
 * no-ops safely when the asset is absent (every device of
 * record migrated natively through vc69–vc72). The OAuth
 * trampoline below stays live: the Settings › Wallet doors
 * consume the oauth.result event this door delivers (states
 * "nova-wallet-*"). (vc94 Order 12: the Google Workspace leg
 * that also consumed it is removed with the Google
 * connector; the trampoline itself serves Wallet and
 * stands.)
 */
public class MainActivity extends Activity {
    // v11.6 (default assistant): the system assistant-role dialog
    // (RoleManager.createRequestRoleIntent) returns through
    // onActivityResult with this code; the bridge re-reads the held
    // state and reports it to the page. The dialog is the ONLY grant
    // path — Nova can never grant herself the role.
    public static final int ASSISTANT_ROLE_REQUEST = 7741;
    // v12.6 (Lane E): Health Connect permission-contract result
    // returns through onActivityResult with this code.
    public static final int HEALTH_PERMISSIONS_REQUEST = 7742;

    public static final String[] ALL_PERMISSIONS = new String[]{
            Manifest.permission.SEND_SMS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS,
            // v11 Scope B: answering/ending calls and reading Bluetooth
            // state (BLUETOOTH_CONNECT is a compile-time-inlined string
            // constant, safe on pre-31 devices where it is unknown).
            Manifest.permission.ANSWER_PHONE_CALLS,
            Manifest.permission.BLUETOOTH_CONNECT,
            // v11 Scope B addendum: real on-device phone calendar access.
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
            // Panel fix: mobile-data state reads and call-state checks
            // (answer verification) need READ_PHONE_STATE.
            Manifest.permission.READ_PHONE_STATE,
            // vc86: the sms tool reads the SMS store and live capture
            // listens for new texts; the device_files photos leg reads
            // shared images (VISUAL_USER_SELECTED is the API-34
            // partial-grant companion — a compile-time-inlined string
            // constant, safe on older devices where it is unknown).
            Manifest.permission.READ_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
    };

    public void requestAllPermissions() {
        requestAllPermissions(this);
    }

    /* NATIVE REBUILD (fence F-7): static form so the native Kotlin
       host activity gets the identical ask-once behaviour; the
       instance method above delegates, behaviour unchanged. */
    public static void requestAllPermissions(Activity a) {
        if (Build.VERSION.SDK_INT < 23) return;
        /* Ask once, at first run — re-prompting for every declined
           permission on every launch is denial fatigue (v11 panel fix).
           Later grants happen per-feature (Connectors rows, chat flows). */
        android.content.SharedPreferences sp = a.getSharedPreferences("nova_prefs", MODE_PRIVATE);
        if (sp.getBoolean("perms_asked", false)) return;
        int targetSdkVersion = a.getApplicationInfo().targetSdkVersion;
        List<String> missing = new ArrayList<String>();
        for (String p : ALL_PERMISSIONS) {
            try {
                /* vc107 (target 28): POST_NOTIFICATIONS has no runtime
                   regime at target <= 32 — it never enters the ask. */
                if (Manifest.permission.POST_NOTIFICATIONS.equals(p) && targetSdkVersion <= 32) continue;
                if (a.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) missing.add(p);
            } catch (Exception ignored) { /* e.g. POST_NOTIFICATIONS unknown pre-33 handled by platform */ }
        }
        if (!missing.isEmpty()) {
            sp.edit().putBoolean("perms_asked", true).apply();
            a.requestPermissions(missing.toArray(new String[0]), 1001);
        }
    }

    /** The gate (panel seat-3 B1): handles EVERY entry to this
     *  activity. A genuine OAuth redirect — the shape
     *  OAuthRedirect.parse accepts — is delivered to the native
     *  face's bridge host (the postbox) and nothing is built.
     *  Any other intent bounces to NovaMainActivity, whose
     *  account gate decides what renders. Always returns true:
     *  there is no entry under which this activity builds a
     *  surface — vc69 removed the historical WebView body that
     *  once stood behind this gate, so no such code exists. */
    private boolean gateEntry(Intent intent) {
        android.net.Uri data = intent != null ? intent.getData() : null;
        OAuthRedirect.Result r = data != null ? OAuthRedirect.parse(data) : null;
        if (r != null) {
            NovaBridgeHost.INSTANCE.deliverOAuth(r);
            return true;
        }
        startActivity(new Intent(this, NovaMainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        return true;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // THE GATE (panel seat-3 Blocker B1 fix, 2026-11-16; vc69
        // T9 completion): this activity is exported — its intent
        // filter owns the OAuth redirect scheme — and historically
        // built a full WebView surface with the live bridge and NO
        // account gate: a second, ungated front door beside
        // NovaMainActivity's account gate. It now builds NOTHING,
        // and vc69 deleted the unreachable body that proved it: a
        // genuine OAuth redirect is the chartered postbox (parsed
        // result handed to the native face's bridge host), every
        // other entry bounces to the native face, and the activity
        // finishes either way. (vc73: the carried page asset
        // no longer ships; NovaMigration's localStorage
        // fallback no-ops on its absence. The native face
        // hosts its own bridge via NovaBridgeHost.)
        if (gateEntry(getIntent())) {
            finish();
            return;
        }
    }

    // v12.6 (Lane E, zip adoption): OAuth redirect intake.
    // singleTask (manifest) routes a redirect for the running
    // Nova here instead of stacking a second copy.
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        // Same gate as onCreate (seat-3 B1): the postbox or the
        // bounce — this activity builds nothing on any entry.
        if (gateEntry(intent)) {
            finish();
            return;
        }
    }
}
