package com.nova.agent;

import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import java.lang.ref.WeakReference;

/** Live Android state only. Never replay a read or send from a permission callback. */
public final class NovaSmsPermissions {
    private NovaSmsPermissions() {}
    private static WeakReference<Activity> owner = new WeakReference<>(null);
    private static int pending;

    public static Boolean granted(Context ctx, String permission) {
        try {
            return ctx.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private static synchronized boolean reserve(Activity a, int code) {
        Activity old = owner.get();
        if (old != null && !old.isDestroyed() && !old.isFinishing()) return false;
        owner = new WeakReference<>(a);
        pending = code;
        return true;
    }

    public static synchronized void finish(Activity a, int code) {
        if (owner.get() == a && pending == code) owner.clear();
    }

    public static boolean firstRun(Activity a, String[] missing) {
        if (!reserve(a, 1001)) return false;
        try {
            a.requestPermissions(missing, 1001);
            return true;
        } catch (RuntimeException unavailable) {
            finish(a, 1001);
            return false;
        }
    }

    /** Null means the requested operation already has its grant. */
    public static String blocked(Context ctx, Activity a, String permission, int code) {
        Boolean allowed = granted(ctx, permission);
        if (Boolean.TRUE.equals(allowed)) return null;
        if (allowed == null) return "Could not verify " + permission + ". Try again with Nova open.";
        String fallback = "Open Nova to check " + permission + " in Android app permissions.";
        if (a == null || a.isFinishing() || a.isDestroyed()) return fallback;
        if (!reserve(a, code)) return "A permission request is pending. Wait for it to finish, then retry " + permission + ".";
        try {
            a.runOnUiThread(() -> {
                try {
                    if (!a.isFinishing() && !a.isDestroyed() && Boolean.FALSE.equals(granted(a, permission))) {
                        a.requestPermissions(new String[]{permission}, code);
                        return;
                    }
                } catch (RuntimeException unavailable) {
                    // A disappearing activity must not leave future requests blocked.
                }
                finish(a, code);
            });
        } catch (RuntimeException unavailable) {
            finish(a, code);
            return fallback;
        }
        return "Checking " + permission + ". If no prompt appears, check Settings › Apps › Nova › Permissions, then retry.";
    }
}
