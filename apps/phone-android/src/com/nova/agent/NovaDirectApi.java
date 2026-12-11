package com.nova.agent;

/**
 * NovaDirectApi — the enumerated target tables of Nova's own
 * direct route (vc103 / v15.5.16, Scope A; widened vc114 /
 * v15.5.22): the permission / op / settings / config tables
 * and their index helpers. The tables are the whole surface:
 * every argument the route ever took was an index into a
 * table in this class (a permission index, an op index, a
 * settings-key index, a package index) or, for a settings
 * put, a short validated value string — so the set of things
 * the route could name is enumerable from this class alone.
 *
 * vc206 (Section B1): the helper subsystem this contract
 * served (NovaDirectServer, NovaDirectProvider,
 * NovaDirectLink, the payload dex) was removed whole; this
 * file stood for its tables (PERMISSIONS / PERMISSION_OPS /
 * OPS / DIRECT_KINDS / OWN_PACKAGE), which serve standing
 * roads (NovaPermState, NovaSecureSettings, NovaPhoneHands'
 * doc).
 *
 * vc208 (audit fix 5): the binder-delivery machinery the
 * removed helper left behind in this file is out whole —
 * the delivery constants (AUTHORITY, METHOD_DELIVER,
 * EXTRA_TOKEN / EXTRA_BINDER, RESULT_OK, SHELL_UID), the
 * interface token, the transaction codes, the delivery
 * statics (expectedToken / deliveredBinder /
 * notifyDelivered() / awaitDelivered() / clearDelivered())
 * and the app-side transact helpers that called through a
 * delivered binder. Both delivery endpoints were deleted in
 * vc206 and a tree-wide grep found zero callers of any of
 * it. What stands below is the tables and their pure index
 * / value helpers, byte-identical in content and behaviour.
 */
public final class NovaDirectApi {
    private NovaDirectApi() { }

    // Toggle kind strings — identical to PhoneControlSpec's kinds.
    public static final String KIND_BLUETOOTH = "bluetooth";
    public static final String KIND_WIFI = "wifi";
    public static final String KIND_DATA = "data";
    public static final String KIND_NFC = "nfc";
    public static final String KIND_AIRPLANE = "airplane";
    public static final String KIND_HOTSPOT = "hotspot";
    public static final String KIND_LOCATION = "location";

    /** All seven toggle kinds, in PhoneControlSpec table order. */
    public static final String[] KINDS = {
            KIND_WIFI, KIND_BLUETOOTH, KIND_AIRPLANE, KIND_DATA,
            KIND_HOTSPOT, KIND_NFC, KIND_LOCATION,
    };

    /**
     * Kinds with a verified direct route at shell identity
     * (track-a-feasibility-evidence.md: svc wifi / svc data /
     * svc nfc / svc bluetooth, cmd connectivity airplane-mode).
     * Hotspot IS here since the phone-power freeze (v15.5.59,
     * 2026-11-23), on the named verdict of the helper-best audit:
     * the shell tethering COMMAND stays denied (TETHER_PRIVILEGED
     * is signature-only, and no svc/cmd tethering surface exists),
     * but the framework route verifies — TetheringManager reached
     * by reflection from this helper process on a shell-rebased
     * context, a TetheringRequest for TETHERING_WIFI with the
     * entitlement UI suppressed and the entitlement check exempted,
     * judged by the WifiManager.isSoftApEnabled state read. The
     * tapping routes remain its fallback, exactly as for every
     * direct kind. Location has no direct toggle route in the
     * evidence and stays off this table.
     */
    public static final String[] DIRECT_KINDS = {
            KIND_BLUETOOTH, KIND_WIFI, KIND_DATA, KIND_NFC, KIND_AIRPLANE,
            KIND_HOTSPOT,
    };

    /** Pinned refusal reply for a kind with no verified direct leg. */
    public static final String UNVERIFIED = "unverified";

    /** True when kind has a source-verified direct route. */
    public static boolean isDirectKind(String kind) {
        if (kind == null) return false;
        for (String k : DIRECT_KINDS) {
            if (k.equals(kind)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Enumerated target tables (vc114). The app side and the payload
    // read the same tables from this class, so they can never
    // disagree about what an index means.
    // ------------------------------------------------------------------

    /** Her own package — the only package grants, revokes, op
     *  writes and the deviceidle leg ever target. */
    public static final String OWN_PACKAGE = "com.nova.agent";

    /** The sibling package (Nova AI) — read-only witness target. */
    public static final String SIBLING_PACKAGE = "com.nova.ai";

    /** Packages PKG_STATE may read: her own, then the sibling. */
    public static final String[] PACKAGES = {
            OWN_PACKAGE, SIBLING_PACKAGE,
    };

    /**
     * Her manifest's declared permissions of dangerous or
     * development protection level, in manifest order (28). Grants
     * and revokes name a row of this table and her own package
     * only; a permission she does not declare is not in the table
     * and cannot be reached through the helper at all.
     */
    public static final String[] PERMISSIONS = {
            "android.permission.SEND_SMS",
            "android.permission.READ_SMS",
            "android.permission.RECEIVE_SMS",
            "android.permission.READ_MEDIA_IMAGES",
            "android.permission.READ_MEDIA_VISUAL_USER_SELECTED",
            "android.permission.READ_EXTERNAL_STORAGE",
            "android.permission.CAMERA",
            "android.permission.CALL_PHONE",
            "android.permission.READ_CONTACTS",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_COARSE_LOCATION",
            "android.permission.RECORD_AUDIO",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.BLUETOOTH_CONNECT",
            "android.permission.ANSWER_PHONE_CALLS",
            "android.permission.READ_PHONE_STATE",
            "android.permission.READ_CALENDAR",
            "android.permission.WRITE_CALENDAR",
            "android.permission.WRITE_SECURE_SETTINGS",
            "android.permission.health.READ_STEPS",
            "android.permission.health.READ_HEART_RATE",
            "android.permission.health.READ_HEART_RATE_VARIABILITY",
            "android.permission.health.READ_SLEEP",
            "android.permission.health.READ_EXERCISE",
            "android.permission.health.READ_DISTANCE",
            "android.permission.health.READ_TOTAL_CALORIES_BURNED",
            "android.permission.health.READ_WEIGHT",
            "android.permission.health.READ_BLOOD_PRESSURE",
    };

    /**
     * The app-op that shadows each PERMISSIONS row (28, parallel;
     * "" = the permission has no shadow op). PERM_STATE reads the
     * shadow op of a granted permission: an op at ignore or deny
     * behind a standing grant is reported as "op-ignored".
     */
    public static final String[] PERMISSION_OPS = {
            "android:send_sms",
            "android:read_sms",
            "android:receive_sms",
            "",
            "",
            "android:read_external_storage",
            "android:camera",
            "android:call_phone",
            "android:read_contacts",
            "android:fine_location",
            "android:coarse_location",
            "android:record_audio",
            "",
            "",
            "android:answer_phone_calls",
            "android:read_phone_state",
            "android:read_calendar",
            "android:write_calendar",
            "",
            "",
            "",
            "",
            "",
            "",
            "",
            "",
            "",
            "",
    };

    /**
     * The settable app-ops (8): the special-access family minus the
     * charter walls — no notification-listener op, no accessibility
     * op, nothing the owner enables by his own tap.
     */
    public static final String[] OPS = {
            "android:schedule_exact_alarm",
            "android:system_alert_window",
            "android:request_install_packages",
            "android:get_usage_stats",
            "android:picture_in_picture",
            "android:write_settings",
            "android:manage_external_storage",
            "android:read_contacts",
    };

    /** Plain names for OPS (8, parallel). */
    public static final String[] OP_NAMES = {
            "Schedule exact alarms",
            "Draw over other apps",
            "Install unknown apps",
            "Usage access",
            "Picture in picture",
            "Modify system settings",
            "All files access",
            "Read contacts",
    };

    // Wire modes for OP_SET (the server maps them to mode words).
    public static final int OP_MODE_ALLOW = 0;
    public static final int OP_MODE_IGNORE = 1;
    public static final int OP_MODE_DENY = 2;
    public static final int OP_MODE_DEFAULT = 3;

    /**
     * Settings keys the helper may read, and the writable subset it
     * may put. Rows are {namespace, key, access} with access "rw"
     * or "ro"; SETTINGS_WRITABLE is the parallel boolean form.
     */
    public static final String[][] SETTINGS = {
            {"global", "adb_wifi_enabled", "rw"},
            {"system", "screen_off_timeout", "rw"},
            {"global", "bluetooth_on", "ro"},
            {"global", "wifi_on", "ro"},
            {"global", "airplane_mode_on", "ro"},
            {"global", "mobile_data", "ro"},
            {"secure", "location_mode", "ro"},
    };

    /** Parallel to SETTINGS: true where the row is writable. */
    public static final boolean[] SETTINGS_WRITABLE = {
            true, true, false, false, false, false, false,
    };

    /** Index of a permission string in PERMISSIONS, or -1. */
    public static int permIndex(String perm) {
        if (perm == null) return -1;
        for (int i = 0; i < PERMISSIONS.length; i++) {
            if (PERMISSIONS[i].equals(perm)) return i;
        }
        return -1;
    }

    /** Index of an op string in OPS, or -1. */
    public static int opIndex(String op) {
        if (op == null) return -1;
        for (int i = 0; i < OPS.length; i++) {
            if (OPS[i].equals(op)) return i;
        }
        return -1;
    }

    /** Index of a (namespace, key) pair in SETTINGS, or -1. */
    public static int settingIndex(String namespace, String key) {
        if (namespace == null || key == null) return -1;
        for (int i = 0; i < SETTINGS.length; i++) {
            if (SETTINGS[i][0].equals(namespace) && SETTINGS[i][1].equals(key)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Device-config rows the helper may read and write (LEVEL 5,
     * the phantom process slayer): rows are {namespace, key, kind}
     * with kind "int" or "bool" — the value discipline the server
     * enforces before any command runs (validConfigValue). The
     * server side runs the platform `device_config` command for
     * these rows and nothing else; the table is the whole surface.
     * Same rows, same order as NovaPhantomSlayerCore.PROPERTIES —
     * the lane fixture pins the two together.
     */
    public static final String[][] CONFIG = {
            {"activity_manager", "max_phantom_processes", "int"},
            {"activity_manager", "settings_enable_monitor_phantom_procs", "bool"},
    };

    /** Index of a (namespace, key) pair in CONFIG, or -1. */
    public static int configIndex(String namespace, String key) {
        if (namespace == null || key == null) return -1;
        for (int i = 0; i < CONFIG.length; i++) {
            if (CONFIG[i][0].equals(namespace) && CONFIG[i][1].equals(key)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * The value discipline for a CONFIG row: an "int" row takes a
     * decimal integer in [1, 2147483647]; a "bool" row takes
     * exactly "true" or "false". Anything else — null, oversized,
     * control characters, free text — is refused before a command
     * is ever formed.
     */
    public static boolean validConfigValue(int configIndex, String value) {
        if (configIndex < 0 || configIndex >= CONFIG.length) return false;
        if (value == null || value.length() == 0 || value.length() > 16) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x20 || c == 0x7F) return false;
        }
        String kind = CONFIG[configIndex][2];
        if ("bool".equals(kind)) {
            return "true".equals(value) || "false".equals(value);
        }
        if ("int".equals(kind)) {
            try {
                long v = Long.parseLong(value);
                return v >= 1 && v <= 2147483647L;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return false;
    }

    /** Index of a package name in PACKAGES, or -1. */
    public static int pkgIndex(String pkg) {
        if (pkg == null) return -1;
        for (int i = 0; i < PACKAGES.length; i++) {
            if (PACKAGES[i].equals(pkg)) return i;
        }
        return -1;
    }
}
