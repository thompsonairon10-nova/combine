package com.nova.agent;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * v11 Scope B: pure (no android.* imports) spoken-name -> package table
 * for openApp and friends. The DATA that used to live in static
 * initializer blocks inside NovaBridge lives here so it can be unit
 * tested on the JVM (tests/jvm/AppNameResolverTest.java). NovaBridge
 * initializes its KNOWN_APPS / FALLBACK_SYNONYMS fields from the maps
 * exposed here; the resolution logic itself stays in NovaBridge.
 *
 * Known apps: spoken name -> candidate packages, Galaxy-first ordering
 * (generally most common first, OEM variants after — except gallery,
 * which leads with Samsung's package). OEM = the phone maker's own
 * variant; AOSP = the stock Android variant.
 */
public final class AppNameResolver {
    private AppNameResolver() { }

    private static final Map<String, String[]> KNOWN = new LinkedHashMap<String, String[]>();
    private static final Map<String, String[]> FALLBACK = new LinkedHashMap<String, String[]>();

    static {
        KNOWN.put("youtube", new String[]{"com.google.android.youtube"});
        KNOWN.put("youtube music", new String[]{"com.google.android.apps.youtube.music"});
        KNOWN.put("google", new String[]{"com.google.android.googlequicksearchbox"});
        KNOWN.put("gmail", new String[]{"com.google.android.gm"});
        KNOWN.put("mail", new String[]{"com.google.android.gm"});
        KNOWN.put("email", new String[]{"com.google.android.gm"});
        KNOWN.put("chrome", new String[]{"com.android.chrome"});
        KNOWN.put("browser", new String[]{"com.android.chrome"});
        KNOWN.put("firefox", new String[]{"org.mozilla.firefox"});
        KNOWN.put("maps", new String[]{"com.google.android.apps.maps"});
        KNOWN.put("map", new String[]{"com.google.android.apps.maps"});
        KNOWN.put("whatsapp", new String[]{"com.whatsapp"});
        KNOWN.put("instagram", new String[]{"com.instagram.android"});
        KNOWN.put("facebook", new String[]{"com.facebook.katana"});
        KNOWN.put("messenger", new String[]{"com.facebook.orca"});
        KNOWN.put("spotify", new String[]{"com.spotify.music"});
        KNOWN.put("netflix", new String[]{"com.netflix.mediaclient"});
        KNOWN.put("camera", new String[]{"com.android.camera2", "com.sec.android.app.camera", "com.google.android.GoogleCamera"});
        KNOWN.put("play store", new String[]{"com.android.vending"});
        KNOWN.put("playstore", new String[]{"com.android.vending"});
        KNOWN.put("google play", new String[]{"com.android.vending"});
        KNOWN.put("messages", new String[]{"com.google.android.apps.messaging", "com.samsung.android.messaging", "com.android.messaging"});
        KNOWN.put("phone", new String[]{"com.google.android.dialer", "com.samsung.android.dialer", "com.android.dialer"});
        KNOWN.put("dialer", new String[]{"com.google.android.dialer", "com.samsung.android.dialer", "com.android.dialer"});
        KNOWN.put("photos", new String[]{"com.google.android.apps.photos"});
        KNOWN.put("gallery", new String[]{"com.sec.android.gallery3d", "com.google.android.apps.photos", "com.android.gallery3d"});
        KNOWN.put("clock", new String[]{"com.google.android.deskclock", "com.sec.android.app.clockpackage"});
        KNOWN.put("calculator", new String[]{"com.google.android.calculator", "com.sec.android.app.popupcalculator"});
        // com.google.android.documentsui (AOSP Files) has no launcher icon
        // on many phones, so Files by Google leads — it does.
        KNOWN.put("files", new String[]{"com.google.android.apps.nbu.files", "com.sec.android.app.myfiles", "com.google.android.documentsui", "com.android.documentsui"});
        KNOWN.put("my files", new String[]{"com.sec.android.app.myfiles", "com.google.android.documentsui"});
        KNOWN.put("calendar", new String[]{"com.google.android.calendar", "com.samsung.android.calendar"});
        KNOWN.put("contacts", new String[]{"com.google.android.contacts", "com.samsung.android.app.contacts"});
        KNOWN.put("x", new String[]{"com.twitter.android"});
        KNOWN.put("twitter", new String[]{"com.twitter.android"});
    }

    static {
        // Fallback synonyms: tried ONLY when no candidate for the requested
        // name resolves at all — never as a silent substitution while the
        // requested app is installed. "photos" falls back to Samsung Gallery
        // on a phone with no Google Photos; asking for Photos must never
        // open Gallery while Photos is installed (the first-candidate rule
        // alone cannot rescue this — the label layer searches "photos"
        // while the app is labelled "Gallery").
        FALLBACK.put("photos", new String[]{"com.sec.android.gallery3d"});
    }

    /** The full spoken-name -> candidate-packages table (insertion ordered). */
    public static Map<String, String[]> knownApps() { return KNOWN; }

    /** The fallback-synonym table (insertion ordered). */
    public static Map<String, String[]> fallbackSynonyms() { return FALLBACK; }

    /** Lowercase, trim, collapse internal whitespace runs to one space. */
    public static String normalizeName(String s) {
        if (s == null) return "";
        return s.trim().toLowerCase(Locale.US).replaceAll("\\s+", " ");
    }



}
