/*
 * One-shot semantic screen inspect for the Nova UI harness.
 * Adapted from Mika ScreenInspect (Apache License 2.0, Copyright 2026 wangzan101).
 *
 * Uses UiAutomation with FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES.
 * Reads windows on every display when the platform exposes them.
 * Does not click, type, or change settings. Exits after one JSON line.
 */
package com.nova.ui;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.UiAutomation;
import android.graphics.Rect;
import android.os.Build;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.util.SparseArray;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;

public final class NovaUiInspectMain {
    static final int SHELL_UID = 2000;
    static final int MAX_NODES = 400;
    static final int MAX_DEPTH = 40;

    private NovaUiInspectMain() {}

    public static void main(String[] args) {
        if (Process.myUid() != SHELL_UID) {
            fail("shell_required", 2);
        }
        HandlerThread thread = new HandlerThread("nova-ui-inspect");
        thread.start();
        try {
            System.out.println(inspect(thread.getLooper(), displayFilter(args)));
            System.out.flush();
            System.exit(0);
        } catch (Throwable t) {
            fail("screen_unavailable", 1);
        } finally {
            thread.quitSafely();
        }
    }

    private static int displayFilter(String[] args) {
        if (args == null || args.length == 0) return -1;
        try { return Integer.parseInt(args[0]); } catch (NumberFormatException e) { return -1; }
    }

    private static String inspect(Looper looper, int onlyDisplay) throws Exception {
        UiAutomation automation = createAutomation(looper);
        connect(automation);
        try {
            AccessibilityServiceInfo info = automation.getServiceInfo();
            if (info != null) {
                info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                    | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                    | AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
                automation.setServiceInfo(info);
            }
            try { automation.waitForIdle(300, 2000); } catch (Exception ignored) {}
            StringBuilder json = new StringBuilder();
            json.append("{\"status\":\"ok\",\"accessibility_services_suppressed\":false,\"windows\":[");
            int nodes = 0;
            boolean firstWindow = true;
            if (Build.VERSION.SDK_INT >= 30) {
                SparseArray<List<AccessibilityWindowInfo>> all = automation.getWindowsOnAllDisplays();
                for (int i = 0; i < all.size(); i++) {
                    int displayId = all.keyAt(i);
                    if (onlyDisplay >= 0 && displayId != onlyDisplay) continue;
                    List<AccessibilityWindowInfo> windows = all.valueAt(i);
                    if (windows == null) continue;
                    for (AccessibilityWindowInfo window : windows) {
                        if (!firstWindow) json.append(',');
                        firstWindow = false;
                        nodes += appendWindow(json, displayId, window, nodes);
                    }
                }
            } else {
                for (AccessibilityWindowInfo window : automation.getWindows()) {
                    if (!firstWindow) json.append(',');
                    firstWindow = false;
                    nodes += appendWindow(json, 0, window, nodes);
                }
            }
            json.append("],\"node_count\":").append(nodes).append('}');
            return json.toString();
        } finally {
            disconnect(automation);
        }
    }

    private static int appendWindow(StringBuilder json, int displayId, AccessibilityWindowInfo window, int used) {
        Rect rect = new Rect();
        window.getBoundsInScreen(rect);
        json.append("{\"display_id\":").append(displayId)
            .append(",\"id\":").append(window.getId())
            .append(",\"type\":").append(window.getType())
            .append(",\"active\":").append(window.isActive())
            .append(",\"focused\":").append(window.isFocused())
            .append(",\"bounds\":[").append(rect.left).append(',').append(rect.top).append(',')
            .append(rect.right).append(',').append(rect.bottom).append(']')
            .append(",\"title\":").append(quote(window.getTitle()))
            .append(",\"root\":");
        AccessibilityNodeInfo root = window.getRoot();
        int[] count = new int[] { used };
        if (root == null) json.append("null");
        else {
            appendNode(json, root, 0, count);
            root.recycle();
        }
        json.append('}');
        return count[0] - used;
    }

    private static void appendNode(StringBuilder json, AccessibilityNodeInfo node, int depth, int[] count) {
        if (count[0] >= MAX_NODES || depth > MAX_DEPTH) {
            json.append("null");
            return;
        }
        count[0]++;
        Rect rect = new Rect();
        node.getBoundsInScreen(rect);
        boolean password = node.isPassword();
        json.append("{\"packageName\":").append(quote(node.getPackageName()))
            .append(",\"className\":").append(quote(node.getClassName()))
            .append(",\"resourceId\":").append(quote(node.getViewIdResourceName()))
            .append(",\"text\":").append(password ? "null" : quote(node.getText()))
            .append(",\"description\":").append(password ? "null" : quote(node.getContentDescription()))
            .append(",\"password\":").append(password)
            .append(",\"clickable\":").append(node.isClickable())
            .append(",\"longClickable\":").append(node.isLongClickable())
            .append(",\"editable\":").append(node.isEditable())
            .append(",\"scrollable\":").append(node.isScrollable())
            .append(",\"enabled\":").append(node.isEnabled())
            .append(",\"focused\":").append(node.isFocused())
            .append(",\"checked\":").append(node.isChecked())
            .append(",\"selected\":").append(node.isSelected())
            .append(",\"bounds\":[").append(rect.left).append(',').append(rect.top).append(',')
            .append(rect.right).append(',').append(rect.bottom).append(']')
            .append(",\"children\":[");
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            if (i > 0) json.append(',');
            appendNode(json, child, depth + 1, count);
            child.recycle();
        }
        json.append("]}");
    }

    private static UiAutomation createAutomation(Looper looper) throws Exception {
        if (Looper.getMainLooper() == null) Looper.prepareMainLooper();
        Class<?> connectionClass = Class.forName("android.app.UiAutomationConnection");
        Class<?> connectionInterface = Class.forName("android.app.IUiAutomationConnection");
        Object connection = connectionClass.getConstructor().newInstance();
        try {
            Constructor<UiAutomation> ctor = UiAutomation.class.getConstructor(Looper.class, connectionInterface);
            return ctor.newInstance(looper, connection);
        } catch (NoSuchMethodException missing) {
            Constructor<UiAutomation> ctor = UiAutomation.class.getConstructor(android.content.Context.class, connectionInterface);
            return ctor.newInstance(systemContext(looper), connection);
        }
    }

    private static void connect(UiAutomation automation) throws Exception {
        Method connect = UiAutomation.class.getMethod("connect", int.class);
        connect.invoke(automation, UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
    }

    private static void disconnect(UiAutomation automation) {
        try {
            Method disconnect = UiAutomation.class.getMethod("disconnect");
            disconnect.invoke(automation);
        } catch (Throwable ignored) {}
    }

    private static android.content.Context systemContext(Looper looper) throws Exception {
        Class<?> threadClass = Class.forName("android.app.ActivityThread");
        Object thread = threadClass.getMethod("systemMain").invoke(null);
        return (android.content.Context) threadClass.getMethod("getSystemContext").invoke(thread);
    }

    private static String quote(CharSequence value) {
        if (value == null) return "null";
        String text = value.toString();
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else if (c == '\n') out.append("\\n");
            else if (c == '\r') out.append("\\r");
            else if (c < 32) out.append(' ');
            else out.append(c);
        }
        return out.append('"').toString();
    }

    private static void fail(String code, int exit) {
        System.out.println("{\"status\":\"error\",\"code\":\"" + code + "\"}");
        System.out.flush();
        System.exit(exit);
    }
}
