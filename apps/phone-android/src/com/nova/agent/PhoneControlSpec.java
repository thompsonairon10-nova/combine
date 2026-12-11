package com.nova.agent;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * v11 Scope B: pure (no android.* imports) table describing how Nova's
 * hands-and-eyes toggle engine finds each connectivity toggle: the
 * labels its Quick Settings tile may carry, the labels its switch row
 * may carry on the full Settings screen, and the Settings intent action
 * that opens that screen. Kept pure so it is JVM-testable
 * (tests/jvm/PhoneControlSpecTest.java); NovaBridge's toggleKind()
 * consumes it.
 */
public final class PhoneControlSpec {
    private PhoneControlSpec() { }

    private static final class Entry {
        final String displayName;
        final String[] quickSettingsSynonyms;
        final String[] settingsScreenSynonyms;
        final String settingsAction;
        Entry(String displayName, String[] qs, String[] settings, String action) {
            this.displayName = displayName;
            this.quickSettingsSynonyms = qs;
            this.settingsScreenSynonyms = settings;
            this.settingsAction = action;
        }
    }

    private static final Map<String, Entry> TABLE = new LinkedHashMap<String, Entry>();
    static {
        TABLE.put("wifi", new Entry("Wi-Fi",
                new String[]{"Wi-Fi", "WLAN", "WiFi"},
                new String[]{"Use Wi-Fi", "Wi-Fi"},
                "android.settings.WIFI_SETTINGS"));
        TABLE.put("bluetooth", new Entry("Bluetooth",
                new String[]{"Bluetooth"},
                new String[]{"Use Bluetooth", "Bluetooth"},
                "android.settings.BLUETOOTH_SETTINGS"));
        TABLE.put("airplane", new Entry("Airplane mode",
                new String[]{"Airplane mode", "Flight mode"},
                new String[]{"Airplane mode", "Flight mode"},
                "android.settings.AIRPLANE_MODE_SETTINGS"));
        // vc103: data's settings action was NETWORK_OPERATOR_SETTINGS
        // — the carrier-selection screen, which carries no mobile-data
        // switch at all, so that route was dead on any Android.
        // DATA_USAGE_SETTINGS opens the data-usage surface, which
        // carries the mobile-data controls (on One UI: Connections >
        // Data usage, with the Mobile data switch) — a screen where
        // the switch-near-label actuation can actually find a switch.
        // The Settings.Panel internet route remains data's honest end
        // where Android reserves the tap.
        TABLE.put("data", new Entry("Mobile data",
                new String[]{"Mobile data", "Cellular data"},
                new String[]{"Mobile data"},
                "android.settings.DATA_USAGE_SETTINGS"));
        // vc103 synonym posture: specific phrases before plain nouns
        // everywhere, so a first-match text search cannot land on a
        // header/row that merely names the kind now that
        // switch-proximity does the real locating. Lists stay
        // complete (device variance); only the order changes.
        TABLE.put("hotspot", new Entry("Mobile Hotspot",
                new String[]{"Mobile Hotspot", "Portable hotspot", "Hotspot"},
                new String[]{"Mobile Hotspot", "Hotspot"},
                "android.settings.TETHER_SETTINGS"));
        TABLE.put("nfc", new Entry("NFC",
                new String[]{"NFC"},
                new String[]{"Use NFC", "NFC"},
                "android.settings.NFC_SETTINGS"));
        TABLE.put("location", new Entry("Location",
                new String[]{"Location"},
                new String[]{"Use location", "Location"},
                "android.settings.LOCATION_SOURCE_SETTINGS"));
    }

    /** The 7 toggle kinds, in table order. */
    public static String[] kinds() {
        return TABLE.keySet().toArray(new String[0]);
    }

    /** Quick Settings tile label synonyms for a kind, or null if unknown. */
    public static String[] synonymsFor(String kind) {
        Entry e = kind == null ? null : TABLE.get(kind);
        return e == null ? null : e.quickSettingsSynonyms;
    }

    /** Settings-screen switch-row label synonyms for a kind, or null. */
    public static String[] settingsSynonymsFor(String kind) {
        Entry e = kind == null ? null : TABLE.get(kind);
        return e == null ? null : e.settingsScreenSynonyms;
    }

    /** The android.settings.* intent action opening the kind's screen, or null. */
    public static String settingsActionFor(String kind) {
        Entry e = kind == null ? null : TABLE.get(kind);
        return e == null ? null : e.settingsAction;
    }

    /** Human display name for a kind ("Wi-Fi", "Mobile data", ...), or null. */
    public static String displayNameFor(String kind) {
        Entry e = kind == null ? null : TABLE.get(kind);
        return e == null ? null : e.displayName;
    }
}
