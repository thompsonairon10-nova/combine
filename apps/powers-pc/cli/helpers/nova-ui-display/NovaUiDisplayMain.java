/*
 * Task-scoped virtual display holder for the Nova UI harness.
 * Adapted from Mika ShellService.displayFlags and ShellDisplayOps.createVirtualDisplay
 * (Apache License 2.0, Copyright 2026 wangzan101).
 *
 * Runs only for the duration of one authorized ADB shell invocation.
 * It is not a daemon, not a pairing helper, and not an agent runtime.
 */
package com.nova.ui;

import android.content.Context;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.ImageReader;
import android.os.Build;
import android.os.Process;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;

public final class NovaUiDisplayMain {
    static final int SHELL_UID = 2000;
    static final int FLAG_PUBLIC = 1 << 0;
    static final int FLAG_OWN_CONTENT_ONLY = 1 << 3;
    static final int FLAG_SUPPORTS_TOUCH = 1 << 6;
    static final int FLAG_ROTATES_WITH_CONTENT = 1 << 7;
    static final int FLAG_DESTROY_CONTENT_ON_REMOVAL = 1 << 8;
    static final int FLAG_TRUSTED = 1 << 10;
    static final int FLAG_OWN_DISPLAY_GROUP = 1 << 11;
    static final int FLAG_ALWAYS_UNLOCKED = 1 << 12;
    static final int FLAG_TOUCH_FEEDBACK_DISABLED = 1 << 13;
    static final int FLAG_OWN_FOCUS = 1 << 14;
    static final int FLAG_STEAL_TOP_FOCUS_DISABLED = 1 << 16;

    private NovaUiDisplayMain() {}

    public static void main(String[] args) throws Exception {
        if (Process.myUid() != SHELL_UID) {
            System.out.println("{\"ok\":false,\"code\":\"shell_required\"}");
            System.exit(2);
        }
        int width = arg(args, 0, 1080);
        int height = arg(args, 1, 1920);
        int dpi = arg(args, 2, 320);
        if (width < 1 || width > 4096 || height < 1 || height > 4096 || dpi < 72 || dpi > 1000) {
            System.out.println("{\"ok\":false,\"code\":\"invalid_size\"}");
            System.exit(2);
        }
        Context context = systemContext();
        DisplayManager displayManager = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
        ImageReader reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2);
        VirtualDisplay display;
        boolean trusted = true;
        try {
            display = displayManager.createVirtualDisplay(
                "nova-ui", width, height, dpi, reader.getSurface(), displayFlags(Build.VERSION.SDK_INT, true, false));
        } catch (SecurityException first) {
            trusted = false;
            display = displayManager.createVirtualDisplay(
                "nova-ui", width, height, dpi, reader.getSurface(), displayFlags(Build.VERSION.SDK_INT, false, false));
        }
        if (display == null || display.getDisplay() == null) {
            System.out.println("{\"ok\":false,\"code\":\"create_failed\"}");
            System.exit(1);
        }
        int displayId = display.getDisplay().getDisplayId();
        System.out.println("DISPLAY_ID=" + displayId);
        System.out.println("TRUSTED=" + trusted);
        System.out.flush();
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        String line;
        while ((line = in.readLine()) != null) {
            if ("stop".equals(line.trim())) break;
        }
        display.release();
        reader.close();
    }

    static int displayFlags(int sdk, boolean trusted, boolean focusWindow) {
        int flags = FLAG_PUBLIC | FLAG_OWN_CONTENT_ONLY | FLAG_SUPPORTS_TOUCH
            | FLAG_ROTATES_WITH_CONTENT | FLAG_DESTROY_CONTENT_ON_REMOVAL;
        if (sdk >= 33) {
            flags |= FLAG_TOUCH_FEEDBACK_DISABLED;
            if (trusted) flags |= FLAG_TRUSTED | FLAG_OWN_DISPLAY_GROUP | FLAG_ALWAYS_UNLOCKED;
        }
        if (sdk >= 34 && trusted) {
            flags |= FLAG_OWN_FOCUS;
            if (!focusWindow) flags |= FLAG_STEAL_TOP_FOCUS_DISABLED;
        }
        return flags;
    }

    private static int arg(String[] args, int index, int fallback) {
        if (args == null || index >= args.length) return fallback;
        try { return Integer.parseInt(args[index]); } catch (NumberFormatException e) { return fallback; }
    }

    private static Context systemContext() throws Exception {
        Class<?> threadClass = Class.forName("android.app.ActivityThread");
        Method systemMain = threadClass.getMethod("systemMain");
        Object thread = systemMain.invoke(null);
        Method getSystemContext = threadClass.getMethod("getSystemContext");
        return (Context) getSystemContext.invoke(thread);
    }
}
