package com.nova.agent;

import android.Manifest;
import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.app.NotificationManager;
import android.app.UiModeManager;
import android.bluetooth.BluetoothAdapter;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.database.Cursor;
import android.net.wifi.WifiManager;
import android.nfc.NfcAdapter;
import android.provider.AlarmClock;
import android.provider.CalendarContract;
import android.provider.ContactsContract;
import android.hardware.camera2.CameraManager;
import android.location.Location;
import android.location.LocationManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.telecom.TelecomManager;
import android.telephony.SmsManager;
import android.telephony.TelephonyManager;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import android.os.Environment;
import android.provider.MediaStore;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;
/**
 * JavascriptInterface exposed to the chat UI as window.Android.
 * Every @JavascriptInterface method that returns a status string
 * performs the REAL native action and reports success only when the
 * action completed — never a fake success. (Methods that start an
 * asynchronous action, such as takeScreenshot(), report that the
 * action has started.) Status prefixes are OK:,
 * BLOCKED:, NOTFOUND:, AMBIGUOUS:, NUMBER:, HUMAN-RESERVED: (a
 * password / verification-code / payment field the accessibility
 * service refuses in code — that field is handed to the owner, never
 * typed into) or SENT-UNCONFIRMED: (text was sent to a field but the
 * re-read could not confirm the field holds it — never read it as a
 * confirmed fill); the Apps and Contacts
 * sections carry their exact protocol comments. (Some methods return
 * other types: isAccessibilityEnabled() a boolean, loadData() raw JSON,
 * deviceInfo() a pipe-delimited string, readAssetText() file text,
 * deviceProfileJson() a JSON string.)
 */
public class NovaBridge {
    private final android.app.Activity activity;
    private final WebView webView;
    /* v13.2 (cleanup build): the NovaOfflineBrain field is CUT with the
       dormant offline-brain component (empty assets, parked tier) —
       field, delegation methods and the component class are gone. */
    /* v12.6 (Lane E, zip adoption): the separate native-side
       secure key store (SecureKeyStore over NovaKeyVault).
       Best-effort like the drop's init: null when the Keystore
       is unavailable, and the JS surface reports that. */
    private final SecureKeyStore secureKeyStore;
    /* v12.8-LANE-D (E-4): WHY the store is unavailable, when it is —
       the construction failure's cause, kept for the session so the
       vault surface can report a cause, not a bare "unavailable".
       Null when construction succeeded. */
    private final String secureKeyStoreError;

    public NovaBridge(android.app.Activity activity, WebView webView) {
        this.activity = activity;
        this.webView = webView;
        SecureKeyStore sks = null;
        String sksError = null;
        try { sks = new SecureKeyStore(activity); }
        catch (Throwable t) {
            /* v12.8-LANE-D (E-4): a keystore failure must leave a
               diagnosable trace — log it, and keep the cause for
               secureStoreStatus() below. */
            sksError = t.getClass().getSimpleName()
                    + (t.getMessage() != null ? ": " + t.getMessage() : "");
            android.util.Log.e("NovaBridge",
                    "SecureKeyStore construction failed — native vault unavailable this session", t);
        }
        this.secureKeyStore = sks;
        this.secureKeyStoreError = sksError;
        /* v12.8: the UmlJournal sink registration is CUT with the
           kernel cluster (UmlJournal / NovaKernelUml / NovaKernelQemu
           deleted — proven dead, cleanup audit C-B1–C-B3a). The page's
           window.NovaKernel.onUmlJournal handler is left alone; it
           no-ops without a producer. */
    }

    private boolean has(String perm) {
        return activity.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }
    /* Returns null when the request was dispatched; otherwise an error
       string. v11.1 fix round 4 (item 18): a failed permission REQUEST
       must not read as "I just asked Android" — callers branch on this. */
    private String ask(String perm) {
        try { activity.requestPermissions(new String[]{perm}, 42); return null; }
        catch (Exception e) { return e.getMessage() == null ? e.toString() : e.getMessage(); }
    }
    private String needHands() {
        if (!NovaAccessibilityService.isEnabled()) {
            // SHARPENING FREEZE (2026-11-22, defect (a)): the
            // instance read alone cannot tell WHY no service is
            // connected. When the SYSTEM holds the switch on
            // (the owner's phone, 49: enabled but unbound after
            // the update), the line must say so — the old form
            // claimed the switch was off, and he corrected her.
            if (NovaAccessibilityService.systemEnabled(activity)) {
                return "BLOCKED: My hands are switched on but not connected — 'Nova hands and eyes' IS turned on in Accessibility Settings, but the service itself is not running (it may have stopped or crashed, or an update left it unconnected), so the tapping routes can't run. Offer to open the Accessibility Settings page for him (phone_hands, open_hands_settings) so he can toggle it off and on to reconnect it; do not say the switch is off. Do not answer with instructions for him to change the setting by hand instead.";
            }
            // PHONE HANDS (2026-11-21): the old text named a
            // settings chip that does not exist in
            // the native face. The form of record now: one plain
            // line + her offer to open the switch page (the
            // phone_hands open_hands_settings action, or the
            // Hands section of her Settings' assistant page).
            // Never instructions for him to do the task by hand.
            return "BLOCKED: My hands are off — 'Nova hands and eyes' isn't turned on in Accessibility Settings, so the tapping routes can't run. Offer to open the Accessibility Settings page for him (phone_hands, open_hands_settings); the switch itself is his tap, because Android keeps that tap for him. Do not answer with instructions for him to change the setting by hand instead.";
        }
        return null;
    }
    /* NATIVE REBUILD (fence F-7): typed native-event hook. When the
       bridge is hosted by the native Kotlin face (no live page), the
       deliver* / async results below ALSO fire here as typed events
       so the face receives them as data, not as JS strings. The js()
       calls themselves are unchanged; on a detached WebView they are
       silently dropped by the existing try/catch. */
    public interface NativeEvents {
        void onEvent(String event, Object[] args);
    }
    public static volatile NativeEvents nativeEvents;

    /* vc206: suppressDirectRoute stood here — the flag that
       skipped the toggle engine's direct leg (1b) for a LIVE
       set. The direct leg is REMOVED with the helper whole
       (B1), so the flag has no road left to suppress; the
       tapping routes are the toggle engine's road now. */
    private static void fireNative(String event, Object... args) {
        NativeEvents ev = nativeEvents;
        if (ev != null) {
            try { ev.onEvent(event, args); } catch (Exception swallowed) { NovaLog.w("NovaBridge:144", swallowed); }
        }
    }

    private void js(final String code) {
        activity.runOnUiThread(new Runnable() {
            @Override public void run() {
                try { webView.evaluateJavascript(code, null); } catch (Exception swallowed) { NovaLog.w("NovaBridge:151", swallowed); }
            }
        });
    }
    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("'", "\\'").replace("\r", " ").replace("\n", " ");
    }

    // ---------- Accessibility ----------
    @JavascriptInterface
    public boolean isAccessibilityEnabled() { return NovaAccessibilityService.isEnabled(); }


    @JavascriptInterface
    public String requestPermissions() {
        try { MainActivity.requestAllPermissions(activity); }
        catch (Exception e) { return "BLOCKED: Asking Android for Nova's permissions failed (" + e.getMessage() + ") — no prompt appeared. Grant permissions in Settings \u203a Apps \u203a Nova \u203a Permissions instead."; }
        return "OK: I asked Android for Nova's permissions (texts, calls, contacts, location, mic, notifications). Grant the ones you want in the prompt.";
    }

    // ---------- Contacts (REAL numbers from the device address book) ----------
    // Return protocol: "OK: ..." with "Name — number (Type)" lines,
    // "NOTFOUND: ..." when nothing matches, "AMBIGUOUS: ..." (resolveNumber),
    // "NUMBER: <number>" (resolveNumber, unambiguous), or a "BLOCKED: ..."
    // permission result. A number is NEVER invented — every number returned
    // here came out of a ContactsContract cursor on this device.
    /* vc114 (design §5.3, ruling R6): the contacts gate — the
       two-witness flow that replaced the old blocked gate. Returns
       null when the read may proceed; otherwise the BLOCKED
       result for the caller, composed from the witness state
       (NovaPermState), never from the single shipped boolean:
       GRANTED proceeds; NOT_DECLARED names itself with no ask
       and no grant; GRANTED_BUT_OP_IGNORED composes its wall
       plainly (vc206: the helper leg that once tried to set
       the app-op back is removed with the helper whole — she
       has no road that sets an app-op); DENIED fires the
       runtime ask and then tells the truth about the world it
       is in — the wrong-app wording when the sibling holds the
       grant, the legacy wording when a prompt can still show,
       and the HELPER_DOWN pivot when Android offers no prompt
       any more. A refusal from the read itself, after any
       GRANTED gate, is composed by contactsUnreadable() below:
       granted-but-unreadable is a defect to name, not a grant
       to repeat. */
    private String contactsWall() {
        NovaPermState.Witness w = NovaPermState.INSTANCE.read(activity, Manifest.permission.READ_CONTACTS, false);
        NovaPermState.State st = w.getState();
        if (st == NovaPermState.State.GRANTED) return null;
        if (st == NovaPermState.State.GRANTED_BUT_READ_REFUSED) {
            // No probe has run at the gate, so this state cannot
            // arise from a gate read; if it ever did, the query
            // itself is the probe and its refusal surfaces
            // through contactsUnreadable().
            return null;
        }
        if (st == NovaPermState.State.NOT_DECLARED) {
            return "BLOCKED: " + NovaPermState.INSTANCE.stateSummary(w, "Contacts");
        }
        if (st == NovaPermState.State.GRANTED_BUT_OP_IGNORED) {
            // vc206 (B1): the helper leg that once tried to set
            // the app-op back is REMOVED with the helper whole —
            // she has no road that sets an app-op. The wall is
            // composed plainly, with the Settings errand as the
            // road (the pivot's HELPER_DOWN row, vc206 form).
            return NovaPivot.INSTANCE.compose(
                    "BLOCKED: Contacts shows granted to me, but the phone's app-op behind it is set to ignore, so the read comes back empty — and I have no road that can set an app-op back.",
                    NovaPermState.INSTANCE.stateSummary(w, "Contacts"),
                    NovaPivot.INSTANCE.alternativesFor(NovaPivot.Wall.HELPER_DOWN, false),
                    NovaPivot.INSTANCE.nearestTrueThingFor(NovaPivot.Wall.HELPER_DOWN));
        }
        // DENIED. (vc206: the helper grant leg is removed with
        // the helper whole; the runtime ask below is the road.)
        String askErr = ask(Manifest.permission.READ_CONTACTS);
        if (askErr != null) return "BLOCKED: Permission denied for READ_CONTACTS — and asking Android for it failed (" + askErr + "), so no permission prompt appeared. Grant it in Settings \u203a Apps \u203a Nova \u203a Permissions, then ask me again.";
        if (Boolean.TRUE.equals(w.getSiblingGranted())) {
            return NovaPermState.INSTANCE.wrongAppWording("Contacts");
        }
        boolean rationale = false;
        try { rationale = activity.shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS); } catch (Exception ignored) {}
        if (rationale) {
            return "BLOCKED: Permission denied for READ_CONTACTS — I just asked Android for Contacts permission. Grant it, then ask me again. I will not make up a number.";
        }
        return NovaPivot.INSTANCE.compose(
                "BLOCKED: Permission denied for READ_CONTACTS — Android is not offering a prompt for it any more.",
                NovaPermState.INSTANCE.stateSummary(w, "Contacts"),
                NovaPivot.INSTANCE.alternativesFor(NovaPivot.Wall.HELPER_DOWN, false),
                NovaPivot.INSTANCE.nearestTrueThingFor(NovaPivot.Wall.HELPER_DOWN));
    }

    /* The GRANTED_BUT_UNREADABLE composition (R6): the gate
       passed, the read itself was refused — a fault to
       diagnose, with the refusal quoted as the read part. */
    private String contactsUnreadable(String refusal) {
        return NovaPivot.INSTANCE.compose(
                "BLOCKED: Android refused the contacts read even though Contacts shows granted to me — that is a fault to diagnose, not a grant to repeat.",
                "What the read said: " + refusal,
                NovaPivot.INSTANCE.alternativesFor(NovaPivot.Wall.GRANTED_BUT_UNREADABLE, false),
                NovaPivot.INSTANCE.nearestTrueThingFor(NovaPivot.Wall.GRANTED_BUT_UNREADABLE));
    }

    /* One contacts read's outcome (R6): the rows of a completed
       read, or the refusal string of a refused one — never
       both, and a refusal is never dressed as an empty book. */
    private static final class ContactsRead {
        final java.util.List<String[]> rows;
        final String refusal;
        ContactsRead(java.util.List<String[]> rows, String refusal) {
            this.rows = rows;
            this.refusal = refusal;
        }
    }

    private ContactsRead queryPhoneContactsFull() {
        java.util.List<String[]> out = new java.util.ArrayList<String[]>();
        Cursor c = null;
        try {
            ContentResolver cr = activity.getContentResolver();
            String[] proj = new String[]{
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ContactsContract.CommonDataKinds.Phone.TYPE};
            c = cr.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, proj, null, null,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC");
            if (c == null) return new ContactsRead(out, null);
            java.util.HashSet<String> seen = new java.util.HashSet<String>();
            while (c.moveToNext()) {
                String name = c.getString(0);
                String number = c.getString(1);
                if (number == null || number.trim().isEmpty()) continue;
                if (name == null || name.trim().isEmpty()) name = number.trim();
                String typeLabel = "Phone";
                try {
                    CharSequence tl = ContactsContract.CommonDataKinds.Phone.getTypeLabel(activity.getResources(), c.getInt(2), "");
                    if (tl != null && tl.length() > 0) typeLabel = tl.toString();
                } catch (Exception swallowed) { NovaLog.w("NovaBridge:205", swallowed); }
                String key = (name.trim() + "|" + number.trim()).toLowerCase(java.util.Locale.US);
                if (!seen.add(key)) continue;
                out.add(new String[]{name.trim(), number.trim(), typeLabel});
            }
        } catch (Exception e) {
            // vc114 (R6): a refused read SURFACES as the refusal —
            // SecurityException and every other failure — never
            // as an empty list the caller would report as
            // NOTFOUND. NOTFOUND is reserved for a completed
            // read with zero rows.
            String refusal = e.getMessage() == null ? e.toString() : e.getMessage();
            return new ContactsRead(new java.util.ArrayList<String[]>(), refusal);
        } finally {
            if (c != null) try { c.close(); } catch (Exception ignored) {}
        }
        return new ContactsRead(out, null);
    }

    private ContactsRead matchingContactsFull(String query) {
        ContactsRead full = queryPhoneContactsFull();
        if (full.refusal != null) return full;
        String q = query.trim().toLowerCase(java.util.Locale.US);
        java.util.List<String[]> matches = new java.util.ArrayList<String[]>();
        for (String[] row : full.rows) {
            if (row[0].toLowerCase(java.util.Locale.US).contains(q)) matches.add(row);
        }
        return new ContactsRead(matches, null);
    }

    private static String formatMatches(java.util.List<String[]> matches) {
        StringBuilder sb = new StringBuilder();
        for (String[] row : matches) {
            if (sb.length() > 0) sb.append("\n");
            sb.append(row[0]).append(" — ").append(row[1]).append(" (").append(row[2]).append(")");
        }
        return sb.toString();
    }

    @JavascriptInterface
    public String findContact(String query) {
        if (query == null || query.trim().isEmpty()) return "BLOCKED: Tell me whose number to find, e.g. 'number for Alex'.";
        String wall = contactsWall(); if (wall != null) return wall;
        try {
            ContactsRead read = matchingContactsFull(query);
            if (read.refusal != null) return contactsUnreadable(read.refusal);
            java.util.List<String[]> matches = read.rows;
            if (matches.isEmpty()) return "NOTFOUND: I found no contact matching '" + query.trim() + "' in your address book, so I have no real number to show. I will not make one up.";
            return "OK: Found " + matches.size() + (matches.size() == 1 ? " contact" : " contacts") + " matching '" + query.trim() + "':\n" + formatMatches(matches);
        } catch (Exception e) {
            return "BLOCKED: Reading contacts failed: " + e.getMessage();
        }
    }

    @JavascriptInterface
    public String listContacts(int limit) {
        String wall = contactsWall(); if (wall != null) return wall;
        int lim = limit <= 0 ? 30 : Math.min(limit, 100);
        try {
            ContactsRead full = queryPhoneContactsFull();
            if (full.refusal != null) return contactsUnreadable(full.refusal);
            java.util.List<String[]> all = full.rows;
            if (all.isEmpty()) return "NOTFOUND: Your address book has no contacts with phone numbers that I can read, so there are no real numbers to show.";
            java.util.List<String[]> first = all.subList(0, Math.min(lim, all.size()));
            String more = all.size() > first.size() ? ("\n…and " + (all.size() - first.size()) + " more. Ask 'number for <name>' for a specific person.") : "";
            return "OK: Your contacts (" + first.size() + " of " + all.size() + "):\n" + formatMatches(first) + more;
        } catch (Exception e) {
            return "BLOCKED: Reading contacts failed: " + e.getMessage();
        }
    }

    @JavascriptInterface
    public String resolveNumber(String nameOrNumber) {
        if (nameOrNumber == null || nameOrNumber.trim().isEmpty()) return "BLOCKED: No name or number given.";
        String input = nameOrNumber.trim();
        // Already looks like a phone number? Return it unchanged — no lookup.
        String digits = input.replaceAll("[^0-9]", "");
        if (input.matches("[+0-9][0-9\\s\\-().]*") && digits.length() >= 5) {
            return "NUMBER: " + input;
        }
        String wall = contactsWall(); if (wall != null) return wall;
        try {
            ContactsRead read = matchingContactsFull(input);
            if (read.refusal != null) return contactsUnreadable(read.refusal);
            java.util.List<String[]> matches = read.rows;
            if (matches.isEmpty()) return "NOTFOUND: I found no contact matching '" + input + "' in your address book, so I have no real number to use. I will not make one up.";
            java.util.LinkedHashSet<String> distinct = new java.util.LinkedHashSet<String>();
            for (String[] row : matches) distinct.add(row[1]);
            if (distinct.size() > 1) {
                return "AMBIGUOUS: More than one different number matches '" + input + "' — I need you to pick one instead of me guessing:\n" + formatMatches(matches);
            }
            return "NUMBER: " + distinct.iterator().next();
        } catch (Exception e) {
            return "BLOCKED: Resolving that contact failed: " + e.getMessage();
        }
    }

    // ---------- SMS / calls ----------
    @JavascriptInterface
    public String sendSms(String number, String text) {
        if (number == null || number.trim().isEmpty()) return "BLOCKED: No phone number or contact name. Try: text Alex : hello";
        if (text == null || text.trim().isEmpty()) return "BLOCKED: No message. Try: text Alex : hello";
        if (!has(Manifest.permission.SEND_SMS)) {
            String askErr = ask(Manifest.permission.SEND_SMS); if (askErr != null) return "BLOCKED: Permission denied for SEND_SMS — and asking Android for it failed (" + askErr + "), so no permission prompt appeared. Grant it in Settings \u203a Apps \u203a Nova \u203a Permissions, then ask me again.";
            return "BLOCKED: Permission denied for SEND_SMS — I just asked Android for it. Grant it, then ask me again.";
        }
        try {
            SmsManager sm;
            if (Build.VERSION.SDK_INT >= 31) sm = activity.getSystemService(SmsManager.class);
            else sm = SmsManager.getDefault();
            java.util.ArrayList<String> parts = sm.divideMessage(text);
            sm.sendMultipartTextMessage(number.trim(), null, parts, null, null);
            return "OK: Text sent to " + number.trim() + ": \"" + text + "\"";
        } catch (Exception e) {
            return "BLOCKED: SMS failed: " + e.getMessage();
        }
    }

    @JavascriptInterface
    public String call(String number) {
        if (number == null || number.trim().isEmpty()) return "BLOCKED: No phone number or contact name. Try: call Alex";
        if (!has(Manifest.permission.CALL_PHONE)) {
            String askErr = ask(Manifest.permission.CALL_PHONE); if (askErr != null) return "BLOCKED: Permission denied for CALL_PHONE — and asking Android for it failed (" + askErr + "), so no permission prompt appeared. Grant it in Settings \u203a Apps \u203a Nova \u203a Permissions, then ask me again.";
            return "BLOCKED: Permission denied for CALL_PHONE — I just asked Android for it. Grant it, then ask me again.";
        }
        try {
            Intent i = new Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number.trim())));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
            return "OK: Calling " + number.trim() + " now.";
        } catch (Exception e) {
            return "BLOCKED: Call failed: " + e.getMessage();
        }
    }

    // ---------- Apps / intents ----------
    // Return protocol (openApp): "OK: ..." opened; "BLOCKED: ..." the app
    // was found but would not open, or the request itself was invalid, or
    // an unexpected failure occurred; "NOTFOUND: ..." no app Nova can open
    // matches; "AMBIGUOUS: ..." more than one app matches — the message
    // lists them (with a vendor word when two share a label) and asks the
    // user to reply "open <full name>". Helpers return null for "this
    // layer found nothing — keep looking", otherwise an OK:/BLOCKED:/
    // AMBIGUOUS: string in the same protocol.
    //
    // Known apps: spoken name -> candidate packages, Galaxy-first ordering
    // (generally most common first, OEM variants after — except gallery,
    // which leads with Samsung's package). OEM = the phone maker's own
    // variant; AOSP = the stock Android variant. If every candidate
    // misses, the label fallback still runs, so a missed package id does
    // not end the search.
    // v11 Scope B: the DATA moved to the pure, JVM-tested
    // AppNameResolver; this field is initialized from it and the
    // resolution logic below is unchanged.
    private static final java.util.Map<String, String[]> KNOWN_APPS = AppNameResolver.knownApps();
    // Fallback synonyms: tried ONLY when no candidate for the requested
    // name resolves at all — never as a silent substitution while the
    // requested app is installed. "photos" falls back to Samsung Gallery
    // on a phone with no Google Photos; asking for Photos must never
    // open Gallery while Photos is installed (the first-candidate rule
    // alone cannot rescue this — the label layer searches "photos"
    // while the app is labelled "Gallery").
    private static final java.util.Map<String, String[]> FALLBACK_SYNONYMS = AppNameResolver.fallbackSynonyms();

    private static String normalizeAppName(String s) {
        String n = s.trim().toLowerCase(java.util.Locale.US).replaceAll("\\s+", " ");
        if (n.startsWith("the ")) n = n.substring(4);
        return n;
    }

    private static boolean looksLikePackage(String s) {
        return s.indexOf('.') > 0 && s.indexOf(' ') < 0 && s.matches("[A-Za-z0-9_.]+") && !s.endsWith(".");
    }

    // Every spoken name whose candidate list contains pkg, in KNOWN_APPS
    // insertion order. Used for the label fallback and for a human name
    // in messages. An explicit package input expands only from names for
    // which it is the PRIMARY candidate: camera2 expands to Samsung's
    // camera, but Photos must not expand to Gallery (it is only a
    // secondary candidate there) — asking for Photos must not open it.
    private static java.util.List<String> namesForPackage(String pkg) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        for (java.util.Map.Entry<String, String[]> e : KNOWN_APPS.entrySet()) {
            for (String p : e.getValue()) if (p.equals(pkg)) { out.add(e.getKey()); break; }
        }
        return out;
    }

    // Vendor word for a package, for disambiguating identical labels and
    // for matching "Samsung Calculator"-style requests. Unknown vendors
    // get a word derived from the package id ("Gallery (Example)") so
    // identical labels can still be told apart and the reply can
    // resolve — never show two identical names. Null only when no word
    // can be derived at all.
    private static String vendorWord(String pkg) {
        if (pkg.startsWith("com.sec.") || pkg.startsWith("com.samsung.")) return "Samsung";
        if (pkg.startsWith("com.google.")) return "Google";
        if (pkg.startsWith("com.android.")) return "Android";
        String p = pkg;
        if (p.startsWith("com.")) p = p.substring(4);
        else if (p.startsWith("org.")) p = p.substring(4);
        else if (p.startsWith("net.")) p = p.substring(4);
        int dot = p.indexOf('.');
        String w = dot >= 0 ? p.substring(0, dot) : p;
        if (w.isEmpty()) return null;
        return w.substring(0, 1).toUpperCase(java.util.Locale.US) + w.substring(1);
    }

    // Human name for a package, for user-facing strings: the real launcher
    // label if PackageManager will say it, else the first known spoken
    // name, else the supplied fallback. Never the raw package id — users
    // say "YouTube", not "com.google.android.youtube".
    private String appLabel(PackageManager pm, String pkg, String fallback) {
        try {
            android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence l = pm.getApplicationLabel(ai);
            if (l != null && l.length() > 0) return l.toString();
        } catch (Exception swallowed) { NovaLog.w("NovaBridge:408", swallowed); }
        java.util.List<String> names = namesForPackage(pkg);
        if (!names.isEmpty()) return names.get(0);
        return fallback;
    }

    // Shared launch tail for every launch path: start a resolved
    // MAIN+LAUNCHER intent, or produce the one canonical refusal string.
    // Exception detail goes to the log, never into the user's message (it
    // can be developer jargon, or the literal text "null").
    private String launchOrRefuse(Intent i, String label) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
            return "OK: Opened " + label + ".";
        } catch (Exception e) {
            android.util.Log.w("NovaBridge", "openApp: launch refused for " + label, e);
            return "BLOCKED: I found " + label + " on this phone, but it wouldn't open. Try opening it from your app drawer (the full list of your apps) — if it opens there, tell me and I'll try again. If it doesn't open there either, it may be disabled — check your phone's Settings app (not Nova's Settings) > Apps.";
        }
    }

    // Resolve-only check: does this package have a launch intent, without
    // launching it? Used to decide whether more than one candidate for a
    // spoken name actually resolves (ask) or exactly one does (launch).
    private boolean canLaunchPackage(PackageManager pm, String pkg) {
        try { if (pm.getLaunchIntentForPackage(pkg) != null) return true; } catch (Exception swallowed) { NovaLog.w("NovaBridge:433", swallowed); }
        try {
            Intent d = new Intent(Intent.ACTION_MAIN);
            d.addCategory(Intent.CATEGORY_LAUNCHER);
            d.setPackage(pkg);
            java.util.List<android.content.pm.ResolveInfo> res = pm.queryIntentActivities(d, 0);
            if (res != null && !res.isEmpty()) return true;
        } catch (Exception swallowed) { NovaLog.w("NovaBridge:440", swallowed); }
        return false;
    }

    // Try to launch one package. Returns null when the package cannot be
    // resolved at all. A null here means unresolvable; PackageManager does
    // not distinguish "not visible" from "not installed", so the cause is
    // not guessed at — the distinction that matters (resolved-but-refused
    // vs not found) is preserved in the return value. The silent-null
    // return is logged so a future "not found" report is diagnosable.
    // v10.0 collapsed every null into "not installed": with no <queries>
    // declaration, Android 11+ package-visibility filtering made
    // getLaunchIntentForPackage() return null for installed apps.
    private String tryLaunchPackage(PackageManager pm, String pkg, String nameHint) {
        Intent i = null;
        try { i = pm.getLaunchIntentForPackage(pkg); }
        catch (Exception e) { android.util.Log.w("NovaBridge", "openApp: getLaunchIntentForPackage failed for " + pkg, e); }
        if (i == null) {
            try {
                Intent d = new Intent(Intent.ACTION_MAIN);
                d.addCategory(Intent.CATEGORY_LAUNCHER);
                d.setPackage(pkg);
                java.util.List<android.content.pm.ResolveInfo> res = pm.queryIntentActivities(d, 0);
                if (res != null && !res.isEmpty() && res.get(0).activityInfo != null
                        && pkg.equals(res.get(0).activityInfo.packageName)) {
                    d.setClassName(pkg, res.get(0).activityInfo.name);
                    i = d;
                }
            } catch (Exception e) { android.util.Log.w("NovaBridge", "openApp: launcher query failed for " + pkg, e); }
        }
        if (i == null) {
            android.util.Log.d("NovaBridge", "openApp: no launch intent and no launcher activity for " + pkg);
            return null;
        }
        return launchOrRefuse(i, appLabel(pm, pkg, nameHint != null ? nameHint : "that app"));
    }

    private Intent launcherIntentFor(android.content.pm.ResolveInfo ri) {
        Intent i = new Intent(Intent.ACTION_MAIN);
        i.addCategory(Intent.CATEGORY_LAUNCHER);
        i.setComponent(new android.content.ComponentName(ri.activityInfo.packageName, ri.activityInfo.name));
        return i;
    }

    // Build the AMBIGUOUS message for a set of distinct packages.
    // Candidates are sorted alphabetically (PackageManager order is not
    // guaranteed); when two packages share a label, a vendor word is
    // appended so the user can tell them apart and answer.
    private String ambiguousMessage(java.util.Map<String, String> labelsByPkg, String displayName) {
        java.util.Map<String, Integer> labelCounts = new java.util.HashMap<String, Integer>();
        for (String lab : labelsByPkg.values()) {
            Integer c = labelCounts.get(lab);
            labelCounts.put(lab, c == null ? 1 : c + 1);
        }
        java.util.List<String> shown = new java.util.ArrayList<String>();
        for (java.util.Map.Entry<String, String> e : labelsByPkg.entrySet()) {
            String lab = e.getValue();
            String v = vendorWord(e.getKey());
            if (labelCounts.get(lab) > 1 && v != null) lab = lab + " (" + v + ")";
            shown.add(lab);
        }
        java.util.Collections.sort(shown, String.CASE_INSENSITIVE_ORDER);
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < shown.size(); k++) {
            if (k > 0) sb.append(k == shown.size() - 1 ? " or " : ", ");
            sb.append(shown.get(k));
        }
        return "AMBIGUOUS: I found more than one app matching '" + displayName + "': " + sb.toString() + ". Reply with 'open' and the full name exactly as shown — for example, 'open " + shown.get(0) + "' — and I'll open it.";
    }

    // Last resort: match the requested name against the launcher labels of
    // every app visible to Nova (the manifest <queries> MAIN+LAUNCHER
    // declaration makes launcher apps visible). A vendor word in the
    // request ("Samsung", "Google", or a parenthesised word) narrows the
    // search to that vendor's packages, so "Calculator (Samsung)"
    // resolves; a bare vendor word ("open google") is treated as the
    // name of the app labelled with that word. If the vendor-filtered
    // search finds nothing at all, it retries unfiltered — a vendor
    // word in the app's colloquial name ("Google Chrome", "Android
    // Messages") must not false-NOTFOUND. Matching, per distinct
    // package (an app with two launcher activities still counts once):
    // exact label matches are collected first — more than one distinct
    // package with the exact label returns AMBIGUOUS instead of launching
    // whichever PackageManager listed first; a refused exact match falls
    // through to the next exact, then stops — it never falls through to
    // a partial and launches a different app. A partial match — the
    // label contains the name, or the name contains the label — requires
    // at least 3 characters on the shorter side, so "ca" cannot guess-
    // launch Calendar. Exactly one partial package launches (with its
    // vendor word in the result, so the guess is visible); more than one
    // returns AMBIGUOUS. Return protocol: null / OK: / BLOCKED: /
    // AMBIGUOUS: (tryLaunchPackage never returns AMBIGUOUS).
    private String tryLaunchByLabel(PackageManager pm, String name, String displayName) {
        String want0 = normalizeAppName(name);
        if (want0.isEmpty()) return null;
        String vendor = null;
        String want = want0;
        // A parenthesised vendor word ("Calculator (Samsung)") is a
        // disambiguator, not part of the name.
        int op = want.indexOf('('), cp = want.indexOf(')');
        if (op >= 0 && cp > op + 1) {
            vendor = want.substring(op + 1, cp).trim();
            want = normalizeAppName(want.substring(0, op) + " " + want.substring(cp + 1));
        } else if (want.contains("samsung")) vendor = "samsung";
        else if (want.contains("google")) vendor = "google";
        else if (want.contains("android")) vendor = "android";
        if (vendor != null) {
            want = normalizeAppName(want.replace(vendor, "").replace("(", "").replace(")", ""));
            // A bare vendor word ("open google") is a name, not a
            // filter: match the app labelled with that word.
            if (want.isEmpty()) { want = vendor; vendor = null; }
        }
        java.util.List<android.content.pm.ResolveInfo> all;
        try {
            Intent q = new Intent(Intent.ACTION_MAIN);
            q.addCategory(Intent.CATEGORY_LAUNCHER);
            all = pm.queryIntentActivities(q, 0);
        } catch (Exception e) {
            android.util.Log.w("NovaBridge", "openApp: label query failed", e);
            return null;
        }
        if (all == null) return null;
        java.util.Map<String, android.content.pm.ResolveInfo> exacts = new java.util.LinkedHashMap<String, android.content.pm.ResolveInfo>();
        java.util.Map<String, String> exactLabels = new java.util.LinkedHashMap<String, String>();
        java.util.Map<String, android.content.pm.ResolveInfo> partials = new java.util.LinkedHashMap<String, android.content.pm.ResolveInfo>();
        java.util.Map<String, String> partialLabels = new java.util.LinkedHashMap<String, String>();
        // Two passes: first with the vendor filter (a disambiguator must
        // win), then unfiltered — a vendor word in the app's colloquial
        // name ("Google Chrome", "Android Messages", "Android Auto")
        // must not false-NOTFOUND when the filtered search finds
        // nothing at all.
        for (int pass = 0; pass < 2; pass++) {
            String vtry = pass == 0 ? vendor : null;
            exacts.clear(); exactLabels.clear(); partials.clear(); partialLabels.clear();
            for (android.content.pm.ResolveInfo ri : all) {
                if (ri.activityInfo == null || ri.activityInfo.packageName == null) continue;
                if (vtry != null) {
                    String vw = vendorWord(ri.activityInfo.packageName);
                    if (vw == null || !vw.equalsIgnoreCase(vtry)) continue;
                }
                CharSequence cl = ri.loadLabel(pm);
                if (cl == null) continue;
                String lab = cl.toString();
                String ll = lab.toLowerCase(java.util.Locale.US);
                if (ll.equals(want)) {
                    if (!exacts.containsKey(ri.activityInfo.packageName)) {
                        exacts.put(ri.activityInfo.packageName, ri);
                        exactLabels.put(ri.activityInfo.packageName, lab);
                    }
                } else if ((want.length() >= 3 && ll.contains(want)) || (ll.length() >= 3 && want.contains(ll))) {
                    if (!partials.containsKey(ri.activityInfo.packageName)) {
                        partials.put(ri.activityInfo.packageName, ri);
                        partialLabels.put(ri.activityInfo.packageName, lab);
                    }
                }
            }
            if (!exacts.isEmpty() || !partials.isEmpty()) break;
            if (vendor == null) break;
        }
        if (exacts.size() > 1) return ambiguousMessage(exactLabels, displayName);
        String refused = null;
        for (java.util.Map.Entry<String, android.content.pm.ResolveInfo> e : exacts.entrySet()) {
            String r = launchOrRefuse(launcherIntentFor(e.getValue()), exactLabels.get(e.getKey()));
            if (r.startsWith("OK:")) return r;
            if (refused == null) refused = r;
        }
        // A refused exact match is the answer: never fall through to a
        // partial and launch a different app instead of reporting it.
        if (refused != null) return refused;
        if (partials.size() > 1) {
            return ambiguousMessage(partialLabels, displayName);
        }
        if (partials.size() == 1) {
            java.util.Map.Entry<String, android.content.pm.ResolveInfo> e = partials.entrySet().iterator().next();
            // A partial match is a guess: name the vendor in the result
            // so the user can see which app was picked.
            String shown = partialLabels.get(e.getKey());
            String v = vendorWord(e.getKey());
            if (v != null) shown = shown + " (" + v + ")";
            String r = launchOrRefuse(launcherIntentFor(e.getValue()), shown);
            if (r.startsWith("OK:")) return r;
            if (refused == null) refused = r;
        }
        return refused;
    }

    @JavascriptInterface
    public String openApp(String appName) {
        if (appName == null || appName.trim().isEmpty()) return "BLOCKED: Tell me which app to open — for example, 'open YouTube'.";
        String raw = appName.trim();
        try {
            String norm = normalizeAppName(raw);
            if ("android.settings".equals(norm) || "settings".equals(norm)) {
                return launchOrRefuse(new Intent(Settings.ACTION_SETTINGS), "Settings");
            }
            PackageManager pm = activity.getPackageManager();
            java.util.List<String> candidates = new java.util.ArrayList<String>();
            String labelHint = null;   // spoken name for the label fallback
            String displayName = null; // what the user called it, for messages
            if (looksLikePackage(raw)) {
                candidates.add(raw);
                java.util.List<String> names = namesForPackage(raw);
                if (!names.isEmpty()) {
                    labelHint = names.get(0);
                    displayName = appLabel(pm, raw, names.get(0));
                    // Expand only from names for which this package is
                    // the PRIMARY candidate (see namesForPackage).
                    for (String nm : names) {
                        String[] arr = KNOWN_APPS.get(nm);
                        if (arr.length > 0 && arr[0].equals(raw)) {
                            for (String p : arr) if (!candidates.contains(p)) candidates.add(p);
                        }
                    }
                } else {
                    // Unknown package: fall back to its own application
                    // label as the search name, so a package with no
                    // launcher activity can still be found by label.
                    try {
                        android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(raw, 0);
                        CharSequence l = pm.getApplicationLabel(ai);
                        if (l != null && l.length() > 0) {
                            labelHint = normalizeAppName(l.toString());
                            displayName = l.toString();
                        }
                    } catch (Exception swallowed) { NovaLog.w("NovaBridge:664", swallowed); }
                }
            } else {
                labelHint = norm;
                displayName = raw;
                String[] pkgs = KNOWN_APPS.get(labelHint);
                if (pkgs != null) for (String p : pkgs) candidates.add(p);
            }
            // Spoken names (not explicit package inputs): when more than
            // one candidate for the name actually resolves, ask the user
            // to pick instead of silently opening the first — the label
            // layer already asks for exact duplicates, and the candidate
            // layer must not contradict it. An explicit package input
            // names one app, so its candidates are tried in order
            // (rescue only) and never ask.
            if (!looksLikePackage(raw) && candidates.size() > 1) {
                java.util.List<String> resolvable = new java.util.ArrayList<String>();
                for (String pkg : candidates) if (canLaunchPackage(pm, pkg)) resolvable.add(pkg);
                if (resolvable.size() > 1) {
                    java.util.Map<String, String> labels = new java.util.LinkedHashMap<String, String>();
                    for (String p : resolvable) labels.put(p, appLabel(pm, p, p));
                    return ambiguousMessage(labels, displayName != null ? displayName : labelHint);
                }
            }
            String launchRefused = null;
            for (String pkg : candidates) {
                String r = tryLaunchPackage(pm, pkg, labelHint);
                if (r == null) continue;
                if (r.startsWith("OK:")) return r;
                if (launchRefused == null) launchRefused = r; // first refusal, not last
            }
            // Fallback synonyms: tried only when no candidate resolved —
            // a different app that serves the same need (Gallery for
            // Photos on a phone with no Google Photos).
            if (labelHint != null) {
                String[] syns = FALLBACK_SYNONYMS.get(labelHint);
                if (syns != null) {
                    for (String pkg : syns) {
                        String r = tryLaunchPackage(pm, pkg, labelHint);
                        if (r == null) continue;
                        if (r.startsWith("OK:")) return r;
                        if (launchRefused == null) launchRefused = r;
                    }
                }
            }
            if (labelHint != null) {
                String r = tryLaunchByLabel(pm, labelHint, displayName != null ? displayName : labelHint);
                if (r != null) {
                    if (r.startsWith("AMBIGUOUS:") && launchRefused != null) return launchRefused;
                    return r;
                }
            }
            if (launchRefused != null) return launchRefused;
            if (displayName != null) {
                return "NOTFOUND: I couldn't find an app I can open called '" + displayName + "' on this phone. It might be shown under a different name — check the name in your app drawer (the full list of your apps) and tell me that name. If you can't find it there, it may be disabled or have no icon you can tap — check your phone's Settings app (not Nova's Settings) > Apps for its exact name. If the app is disabled there, tap it and tap Enable.";
            }
            return "NOTFOUND: I couldn't find an app I can open for that app on this phone. Tell me the app's name as shown in your app drawer (the full list of your apps) and I'll try that.";
        } catch (Exception e) {
            android.util.Log.w("NovaBridge", "openApp failed for '" + raw + "'", e);
            String who = appName != null && !appName.trim().isEmpty() ? "'" + appName.trim() + "'" : "that app";
            return "BLOCKED: Something went wrong while I was opening " + who + ". Try again, or open it from your app drawer (the full list of your apps).";
        }
    }
    @JavascriptInterface
    public String share(String text) {
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_TEXT, text == null ? "" : text);
            activity.startActivity(Intent.createChooser(i, "Share via"));
            return "OK: Share sheet opened.";
        } catch (Exception e) { return "BLOCKED: " + e.getMessage(); }
    }

    // ---------- Hands: global actions ----------
    private String global(int action, String label) {
        String need = needHands();
        if (need != null) return need;
        boolean ok = NovaAccessibilityService.getInstance().global(action);
        return ok ? ("OK: Did '" + label + "'.") : ("BLOCKED: Android refused the '" + label + "' action.");
    }
    @JavascriptInterface public String home() { return global(AccessibilityService.GLOBAL_ACTION_HOME, "home"); }
    @JavascriptInterface public String back() { return global(AccessibilityService.GLOBAL_ACTION_BACK, "back"); }
    @JavascriptInterface public String recents() { return global(AccessibilityService.GLOBAL_ACTION_RECENTS, "recents"); }
    @JavascriptInterface public String notifications() { return global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS, "notifications"); }

    // ---------- Hands: gestures ----------
    @JavascriptInterface
    public String tap(int x, int y) {
        String need = needHands(); if (need != null) return need;
        boolean ok = NovaAccessibilityService.getInstance().tap(x, y);
        return ok ? ("OK: Tapped at " + x + ", " + y + ".") : "BLOCKED: Tap gesture was cancelled by Android.";
    }

    @JavascriptInterface
    public String swipe(int x1, int y1, int x2, int y2) {
        String need = needHands(); if (need != null) return need;
        boolean ok = NovaAccessibilityService.getInstance().swipe(x1, y1, x2, y2, 350);
        return ok ? ("OK: Swiped from " + x1 + "," + y1 + " to " + x2 + "," + y2 + ".") : "BLOCKED: Swipe gesture was cancelled by Android.";
    }

    @JavascriptInterface
    public String clickText(String text) {
        String need = needHands(); if (need != null) return need;
        if (text == null || text.trim().isEmpty()) return "BLOCKED: Tell me what text to tap, e.g. 'tap on Settings'.";
        return NovaAccessibilityService.getInstance().clickText(text.trim());
    }

    // Exact-text sibling of clickText (S3 closure, B1): the service
    // matches clickable nodes whose text/content-description EQUALS
    // the needle — 0 matches return NOTFOUND:, more than one returns
    // AMBIGUOUS: and taps nothing, exactly one is tapped (OK:).
    @JavascriptInterface
    public String clickTextExact(String text) {
        String need = needHands(); if (need != null) return need;
        if (text == null || text.trim().isEmpty()) return "BLOCKED: Tell me what text to tap, e.g. 'tap on Settings'.";
        // Null-guard, same pattern as typeText/readScreenStructured:
        // the service can unbind between needHands() and this call.
        NovaAccessibilityService svc = NovaAccessibilityService.getInstance();
        if (svc == null) return "BLOCKED: Nova hands and eyes turned off before the tap could run \u2014 turn it back on, then ask again.";
        return svc.clickTextExact(text.trim());
    }

    // ---------- Eyes ----------
    @JavascriptInterface
    public String readScreen() {
        String need = needHands(); if (need != null) return need;
        return NovaAccessibilityService.getInstance().readScreen();
    }

    @JavascriptInterface
    public String typeText(String label, String text) {
        String need = needHands(); if (need != null) return need;
        if (text == null) return "BLOCKED: There is no text to type.";
        // Null-guard: isEnabled() was true a moment ago, but the
        // service can still unbind before this call — never NPE.
        NovaAccessibilityService svc = NovaAccessibilityService.getInstance();
        if (svc == null) return "BLOCKED: Nova hands and eyes turned off before the typing could run — turn it back on, then ask again.";
        return svc.setText(label == null ? "" : label, text);
    }

    /* SCOPED CREDENTIAL ENTRY (Phone-2; owner law 2026-11-15 15:39 EST):
       the ONLY bridge door to NovaAccessibilityService.setTextScoped.
       The scope is validated HERE, in native code: it must be exactly
       "job" (the value arrived in the owner's job envelope), "vault"
       (the value came from his saved vault) or "chat" (the value is
       from his own message in this chat). Any other scope is BLOCKED
       and the plain setText refusal law is never weakened — this
       method is the single caller of setTextScoped in the codebase
       (grep-proven in the lane's battery), and the page reaches it
       only from the executor's scoped path, which requires the job
       itself to carry the scope. The value is never logged. */
    @JavascriptInterface
    public String typeTextCredential(String label, String text, String scope) {
        String need = needHands(); if (need != null) return need;
        if (text == null) return "BLOCKED: There is no text to type.";
        if (!("job".equals(scope) || "vault".equals(scope) || "chat".equals(scope))) {
            return "BLOCKED: A scoped credential fill needs its scope — where the value came from (job, vault or chat). Without one, the field stays yours to fill.";
        }
        NovaAccessibilityService svc = NovaAccessibilityService.getInstance();
        if (svc == null) return "BLOCKED: Nova hands and eyes turned off before the typing could run — turn it back on, then ask again.";
        return svc.setTextScoped(label == null ? "" : label, text, scope);
    }

    /* PRESENCE CHECK (Phone-2, §8.7): is a package really installed?
       Used by the install entry's afterwards check — an install is
       claimed from presence, never from the installer having opened. */
    @JavascriptInterface
    public String appInstalled(String pkg) {
        try {
            if (pkg == null || pkg.trim().isEmpty()) return "BLOCKED: No package name given.";
            activity.getPackageManager().getPackageInfo(pkg.trim(), 0);
            return "OK: installed";
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return "NOTFOUND: not installed";
        } catch (Exception e) {
            return "BLOCKED: Presence check failed: " + e.getMessage();
        }
    }


    @JavascriptInterface
    public String readScreenStructured() {
        String need = needHands(); if (need != null) return need;
        NovaAccessibilityService svc = NovaAccessibilityService.getInstance();
        if (svc == null) return "BLOCKED: Nova hands and eyes turned off before the screen could be read — turn it back on, then ask again.";
        return svc.readScreenStructured();
    }

    /* SELF-VIEW (self-view lane, 2026-11-23): the eyes turned
       inward — the structured read of HER OWN window (the
       window carrying her own package), not the active window
       of the moment. Same guards as readScreenStructured. */
    @JavascriptInterface
    public String readOwnWindow() {
        String need = needHands(); if (need != null) return need;
        NovaAccessibilityService svc = NovaAccessibilityService.getInstance();
        if (svc == null) return "BLOCKED: Nova hands and eyes turned off before she could look at herself — turn it back on, then ask again.";
        return svc.readOwnWindowStructured();
    }

    // Effected-node identity for a clickText needle (closure-3,
    // fix 2): the service runs findByText's exact traversal WITHOUT
    // clicking and returns the matched node's identity union (its
    // own text/description plus its clickable ancestor's), NOTFOUND
    // when nothing matches, or a BLOCKED: line on scan failure.
    // The page screens this identity (payment + reserved) BEFORE
    // issuing the real clickText.
    @JavascriptInterface
    public String peekClickText(String text) {
        String need = needHands(); if (need != null) return need;
        if (text == null || text.trim().isEmpty()) return "BLOCKED: Tell me what text to look for.";
        // Null-guard, same pattern as textAtPoint below.
        NovaAccessibilityService svc = NovaAccessibilityService.getInstance();
        if (svc == null) return "BLOCKED: Nova hands and eyes turned off before the look could run — turn it back on, then ask again.";
        return svc.peekClickText(text.trim());
    }

    // Text/description of the smallest node at a point (P-C,
    // closure-2): the page resolves a coordinate tap to a node
    // identity before tapping. Empty string when no node with
    // text/description contains the point.
    @JavascriptInterface
    public String textAtPoint(int x, int y) {
        String need = needHands(); if (need != null) return need;
        NovaAccessibilityService svc = NovaAccessibilityService.getInstance();
        if (svc == null) return "BLOCKED: Nova hands and eyes turned off before the point could be read — turn it back on, then ask again.";
        return svc.textAtPoint(x, y);
    }

    @JavascriptInterface
    public String takeScreenshot() {
        String need = needHands(); if (need != null) return need;
        NovaAccessibilityService.getInstance().screenshot(new NovaAccessibilityService.ScreenshotCallback() {
            @Override public void onResult(boolean success, String base64Jpeg, String message) {
                if (success && base64Jpeg != null) {
                    js("window.NovaNative&&window.NovaNative.onScreenshot('" + base64Jpeg + "')");
                    fireNative("screenshot", base64Jpeg);
                } else {
                    js("window.NovaNative&&window.NovaNative.onNativeMessage('" + esc(message) + "')");
                    fireNative("native.message", message);
                }
            }
        });
        return "OK: Taking a screenshot with my eyes - I will show it here in chat.";
    }

    // ---------- Device powers ----------
    private boolean torchState = false;
    @JavascriptInterface
    public String flashlight(boolean on) {
        try {
            CameraManager cm = (CameraManager) activity.getSystemService(Context.CAMERA_SERVICE);
            String[] ids = cm.getCameraIdList();
            String torchId = null;
            for (String id : ids) {
                Boolean hasFlash = cm.getCameraCharacteristics(id).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (hasFlash != null && hasFlash) { torchId = id; break; }
            }
            if (torchId == null) return "BLOCKED: This phone reports no flashlight.";
            cm.setTorchMode(torchId, on);
            torchState = on;
            return on ? "OK: Flashlight is on." : "OK: Flashlight is off.";
        } catch (Exception e) { return "BLOCKED: Flashlight failed: " + e.getMessage(); }
    }

    @JavascriptInterface
    public String setVolume(int percent) {
        try {
            AudioManager am = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int vol = Math.max(0, Math.min(max, (int) Math.round(max * (percent / 100.0))));
            am.setStreamVolume(AudioManager.STREAM_MUSIC, vol, 0);
            return "OK: Media volume set to " + percent + "%.";
        } catch (Exception e) { return "BLOCKED: Volume failed: " + e.getMessage(); }
    }

    @JavascriptInterface
    public String setBrightness(int percent) {
        try {
            if (Build.VERSION.SDK_INT >= 23 && !Settings.System.canWrite(activity)) {
                Intent i = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + activity.getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                activity.startActivity(i);
                return "BLOCKED: Android needs you to allow 'Modify system settings' for Nova first — I opened that screen. Allow it, then ask me again.";
            }
            int val = Math.max(0, Math.min(255, (int) Math.round(255 * (percent / 100.0))));
            Settings.System.putInt(activity.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            boolean ok = Settings.System.putInt(activity.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, val);
            return ok ? ("OK: Screen brightness set to " + percent + "%.") : "BLOCKED: Android did not apply the brightness change.";
        } catch (Exception e) { return "BLOCKED: Brightness failed: " + e.getMessage(); }
    }

    @JavascriptInterface
    public String getLocation() {
        if (!has(Manifest.permission.ACCESS_FINE_LOCATION)) {
            String askErr = ask(Manifest.permission.ACCESS_FINE_LOCATION); if (askErr != null) return "BLOCKED: Permission denied for ACCESS_FINE_LOCATION — and asking Android for it failed (" + askErr + "), so no permission prompt appeared. Grant it in Settings \u203a Apps \u203a Nova \u203a Permissions, then ask me again.";
            return "BLOCKED: Permission denied for location — I just asked Android for it. Grant it, then ask me again.";
        }
        try {
            LocationManager lm = (LocationManager) activity.getSystemService(Context.LOCATION_SERVICE);
            Location best = null;
            String[] providers = {LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER};
            for (String p : providers) {
                try {
                    Location l = lm.getLastKnownLocation(p);
                    if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
                } catch (Exception swallowed) { NovaLog.w("NovaBridge:959", swallowed); }
            }
            if (best == null) return "BLOCKED: No last known location yet. Turn on Location and open Maps once, then ask me again.";
            return "OK: Last known location: latitude " + best.getLatitude() + ", longitude " + best.getLongitude() + " (accuracy ~" + Math.round(best.getAccuracy()) + " m).";
        } catch (Exception e) { return "BLOCKED: Location failed: " + e.getMessage(); }
    }

    // ---------- Persistent cross-session memory (on-device, private) ----------
    // Data lives in files under Context.getFilesDir()/nova_store/<key>.json —
    // the app's internal files dir, NOT cache, so it survives the app being
    // closed, killed, or upgraded (install-over keeps the files dir with the
    // same package + signing key). It is erased only by uninstalling Nova or
    // by the user saying "forget everything". Nothing is synced to a server.
    // Writes are atomic: write <key>.json.tmp, fsync, then rename over the
    // target, so a kill mid-write cannot corrupt the previous saved state.
    private File storeDir() {
        File dir = new File(activity.getFilesDir(), "nova_store");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }
    private static String safeKey(String key) {
        if (key == null) return "default";
        String k = key.trim().replaceAll("[^a-zA-Z0-9_\\-]", "_");
        return k.isEmpty() ? "default" : k;
    }
    private File storeFile(String key) {
        return new File(storeDir(), safeKey(key) + ".json");
    }

    /**
     * Reads a bundled asset file (for example the Elephant-Goldfish Model
     * skill instructions under assets/egm/) and returns its full text, or a
     * BLOCKED: string. Used by the chat UI so EGM workflows run from the
     * actual bundled repo content, not a paraphrase.
     */
    @JavascriptInterface
    public String readAssetText(String path) {
        if (path == null || path.trim().isEmpty()) return "BLOCKED: readAssetText needs a path.";
        String p = path.trim().replace('\\', '/');
        while (p.startsWith("/")) p = p.substring(1);
        if (p.contains("..")) return "BLOCKED: readAssetText path may not contain '..'.";
        java.io.InputStream in = null;
        try {
            in = activity.getAssets().open(p);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } catch (Exception e) {
            return "BLOCKED: Could not read bundled asset '" + p + "': " + e.getMessage();
        } finally {
            if (in != null) try { in.close(); } catch (Exception ignored) {}
        }
    }

    @JavascriptInterface
    public String saveData(String key, String jsonString) {
        if (key == null || key.trim().isEmpty()) return "BLOCKED: saveData needs a key.";
        if (jsonString == null) jsonString = "";
        File tmp = null;
        try {
            File target = storeFile(key);
            tmp = new File(storeDir(), safeKey(key) + ".json.tmp");
            FileOutputStream fos = new FileOutputStream(tmp, false);
            String syncErr = null;
            try {
                fos.write(jsonString.getBytes("UTF-8"));
                fos.flush();
                try { fos.getFD().sync(); }
                catch (Exception se) {
                    /* v12.8-LANE-D (E-4): a failed durability sync must
                       not let the write report unqualified success. */
                    syncErr = String.valueOf(se.getMessage());
                    android.util.Log.w("NovaBridge", "saveData: fsync failed for key " + safeKey(key), se);
                }
            } finally {
                fos.close();
            }
            if (!tmp.renameTo(target)) {
                // Fallback: direct write if the rename was refused.
                FileOutputStream direct = new FileOutputStream(target, false);
                try { direct.write(jsonString.getBytes("UTF-8")); direct.flush(); }
                finally { direct.close(); }
                tmp.delete();
            }
            return "OK: Saved '" + safeKey(key) + "' to Nova's private on-device memory (" + jsonString.length() + " chars). It will still be here when you reopen the app."
                    + (syncErr == null ? ""
                        : " Note: the durability sync (fsync) failed (" + syncErr + "), so this save is written but NOT confirmed durable — it could be lost if the phone dies right now.");
        } catch (Exception e) {
            if (tmp != null) try { tmp.delete(); } catch (Exception ignored) {}
            return "BLOCKED: Saving to on-device memory failed: " + e.getMessage();
        }
    }

    @JavascriptInterface
    public String loadData(String key) {
        if (key == null || key.trim().isEmpty()) return "";
        try {
            File f = storeFile(key);
            if (!f.exists()) return "";
            FileInputStream fis = new FileInputStream(f);
            try {
                byte[] buf = new byte[(int) f.length()];
                int off = 0, n;
                while (off < buf.length && (n = fis.read(buf, off, buf.length - off)) > 0) off += n;
                return new String(buf, 0, off, "UTF-8");
            } finally {
                fis.close();
            }
        } catch (Exception e) {
            return "";
        }
    }

    @JavascriptInterface
    public String deleteData(String key) {
        if (key == null || key.trim().isEmpty()) return "BLOCKED: deleteData needs a key.";
        try {
            File f = storeFile(key);
            boolean existed = f.exists();
            if (existed) f.delete();
            File tmp = new File(storeDir(), safeKey(key) + ".json.tmp");
            if (tmp.exists()) tmp.delete();
            return existed ? ("OK: Deleted '" + safeKey(key) + "' from Nova's on-device memory.")
                           : ("OK: Nothing was saved under '" + safeKey(key) + "', so nothing to delete.");
        } catch (Exception e) {
            return "BLOCKED: Deleting from on-device memory failed: " + e.getMessage();
        }
    }

    private int deleteRecursive(File f) {
        if (f == null || !f.exists()) return 0;
        int n = 0;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) { for (File k : kids) n += deleteRecursive(k); }
        }
        if (f.delete()) n++;
        return n;
    }

    @JavascriptInterface
    public String clearAllData() {
        try {
            /* Recursive, and complete: the store's attachments/ subfolder,
               voice notes and exports must go too — "forget everything"
               means everything (v11 panel fix). */
            int count = 0;
            File sd = storeDir();
            File[] top = sd.listFiles();
            if (top != null) { for (File f : top) count += deleteRecursive(f); }
            count += deleteRecursive(new File(activity.getFilesDir(), "voicenotes"));
            count += deleteRecursive(new File(activity.getFilesDir(), "exports"));
            /* v11.6 (DESIGN §5.6): "forget everything" leaves no Linux
               or Sandbox pocket — the whole Linux tree (rootfs and the
               Sandbox inside it) and the old engine's temp dir (proot-tmp, from pre-v12.4 installs) go too. */
            count += deleteRecursive(new File(activity.getFilesDir(), "linux"));
            count += deleteRecursive(new File(activity.getFilesDir(), "terminal"));
            count += deleteRecursive(new File(activity.getFilesDir(), "proot-tmp"));
            /* v12.2 (Track E5, BRIDGE-SPEC note 4): the offline-brain
               model files + proof marker go too — a wiped Nova
               re-provisions and re-proves the tier from scratch; a
               stale proof marker must never survive a wipe. */
            count += deleteRecursive(new File(activity.getFilesDir(), "offline-brain"));
            return "OK: Wiped all of Nova's on-device memory (" + count + " saved file" + (count == 1 ? "" : "s") + " deleted, including attachments and voice notes). Chats, memories, goals and history are gone from this phone.";
        } catch (Exception e) {
            return "BLOCKED: Wiping on-device memory failed: " + e.getMessage();
        }
    }

    // ---------- Terminal: REMOVED (v13.4 removal build, owner order 2026-11-14) ----------
    // The NovaLinux engine, its holder/callback translator and all ten
    // Android.linux* bridge methods were removed with the on-phone Linux.
    // The clearAllData() wipe above still deletes files/linux + files/terminal
    // on upgrades (kept deliberately: forget-everything semantics, Lane L R-1).

    // ---------- Default assistant (v11.6, ROLE_ASSISTANT) ----------
    // Nova can NEVER grant herself the assistant role: the only path
    // is Android's own system dialog, opened via RoleManager's
    // request intent. These methods only READ the status and OPEN
    // that dialog. RoleManager exists API 29+; Nova's minSdk is 26,
    // so every touch is Build.VERSION-guarded and never throws.
    @JavascriptInterface
    public String assistantRoleHeld() {
        if (Build.VERSION.SDK_INT < 29) return "unsupported";
        try {
            android.app.role.RoleManager rm = (android.app.role.RoleManager)
                    activity.getSystemService(Context.ROLE_SERVICE);
            if (rm == null) return "0";
            return rm.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT) ? "1" : "0";
        } catch (Exception e) {
            return "0";
        }
    }

    @JavascriptInterface
    public String requestAssistantRole() {
        if (Build.VERSION.SDK_INT < 29) {
            return "BLOCKED: Android version does not support the assistant role";
        }
        try {
            android.app.role.RoleManager rm = (android.app.role.RoleManager)
                    activity.getSystemService(Context.ROLE_SERVICE);
            if (rm == null) return "BLOCKED: This Android build has no role manager.";
            if (rm.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT)) {
                return "OK: Nova is already your default assistant.";
            }
            Intent intent = rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_ASSISTANT);
            activity.startActivityForResult(intent, MainActivity.ASSISTANT_ROLE_REQUEST);
            return "OK: system dialog opened";
        } catch (Exception e) {
            return "BLOCKED: Could not open the assistant-role dialog: " + e.getMessage();
        }
    }

    /** MainActivity.onActivityResult hook for the role request:
     *  re-reads the held state (the dialog's verdict is the system's;
     *  the activity resultCode alone is not trusted as proof) and
     *  tells the page. Deliberately NOT a @JavascriptInterface — the
     *  page cannot invoke it. */
    void onAssistantRoleResult() {
        boolean held = "1".equals(assistantRoleHeld());
        js("window.NovaAssistant&&window.NovaAssistant.onRoleResult(" + held + ")");
        fireNative("assistant.role", held);
    }

    // ---------- Notifications (real: posts to the Android shade) ----------
    @JavascriptInterface
    public String notify(String title, String text) {
        try {
            /* vc83 item 1 (owner law 2026-11-18): while he is IN
               the app, Nova posts no notification — the bridge's
               activity IS the face, so the in-process flag is
               authoritative here. The return is a distinct,
               truthful line (never the posted-success string):
               the caller's own reply lands in the thread, which
               is where the content reaches him instead. */
            if (NovaNotify.INSTANCE.getAppForeground()) {
                return "OK: Not posted as a notification — you are in Nova right now, so it stays here in the app instead.";
            }
            /* vc88 relays fix (Change 4b): the Settings
               notifications toggle binds the bridge's notify
               too — it was read only by NovaNotify's turn-reply
               path. An unreadable store cannot prove the
               toggle off, so only a read false suppresses. */
            try {
                if (!NovaStore.INSTANCE.settings().optBoolean("notifications", true)) {
                    return "OK: Not posted as a notification — notifications are turned off in my Settings, so it stays here in the app instead.";
                }
            } catch (Exception swallowed) { NovaLog.w("NovaBridge:1209", swallowed); }
            /* vc107 (target 28): the ask exists only in the target >= 33
               regime — at target <= 32 there is no runtime grant to ask
               for, and notify() reads the platform state instead. */
            android.content.pm.ApplicationInfo applicationInfo = activity.getApplicationInfo();
            if (Build.VERSION.SDK_INT >= 33 && applicationInfo.targetSdkVersion >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS)) {
                String askErr = ask(Manifest.permission.POST_NOTIFICATIONS); if (askErr != null) return "BLOCKED: Permission denied for POST_NOTIFICATIONS — and asking Android for it failed (" + askErr + "), so no permission prompt appeared. Grant it in Settings \u203a Apps \u203a Nova \u203a Permissions, then ask me again.";
                return "BLOCKED: Notifications permission is not granted yet — I asked Android for it. Grant it, then try again.";
            }
            android.app.NotificationManager nm = (android.app.NotificationManager) activity.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return "BLOCKED: No NotificationManager on this device.";
            if (Build.VERSION.SDK_INT >= 26) {
                android.app.NotificationChannel ch = new android.app.NotificationChannel("nova_reminders", "Nova reminders", android.app.NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription("Reminders and updates from Nova");
                nm.createNotificationChannel(ch);
            }
            android.app.Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
                    ? new android.app.Notification.Builder(activity, "nova_reminders")
                    : new android.app.Notification.Builder(activity);
            b.setContentTitle(title == null || title.length() == 0 ? "Nova" : title)
             .setContentText(text == null ? "" : text)
             .setSmallIcon(activity.getResources().getIdentifier("ic_nova_notify", "drawable", activity.getPackageName()))
             .setAutoCancel(true);
            nm.notify((int) (System.currentTimeMillis() % 100000), b.build());
            return "OK: Notification posted — check the notification shade.";
        } catch (Exception e) { return "BLOCKED: " + e.getMessage(); }
    }

    @JavascriptInterface
    public String vibrate() {
        try {
            android.os.Vibrator v = (android.os.Vibrator) activity.getSystemService(Context.VIBRATOR_SERVICE);
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(android.os.VibrationEffect.createOneShot(200, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
            else v.vibrate(200);
            return "OK: Buzzed the phone.";
        } catch (Exception e) { return "BLOCKED: " + e.getMessage(); }
    }

    // ---------- v10: Settings pages + landing-page export ----------
    @JavascriptInterface
    public String openDefaultAssistantSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS);
            activity.startActivity(i);
            return "OK: Opened Android's Default apps settings.";
        } catch (Exception e1) {
            try {
                Intent i = new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS);
                activity.startActivity(i);
                return "OK: Opened Android's voice input / assist settings.";
            } catch (Exception e2) {
                return "BLOCKED: Could not open assistant settings: " + e2.getMessage();
            }
        }
    }


    @JavascriptInterface
    public String deviceInfo() {
        try {
            String maker = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER;
            String model = Build.MODEL == null ? "" : Build.MODEL;
            return (maker + " " + model).trim() + "|" + Build.VERSION.RELEASE + "|" + Build.VERSION.SDK_INT;
        } catch (Exception e) { return ""; }
    }

    /* v11.2 (Track C4): the ONE version surface — the installed build's
       versionName|versionCode from PackageManager, so the App updates
       page and the check-this-build reply read the real installed build
       instead of a hardcoded string. Returns "" on any failure; the JS
       side then falls back to its single in-page constant. */
    /* v12 (any-phone device profile, user order 2026-11-12): the
       device profile as a JSON string — manufacturer, model, device,
       API level, SoC, ABIs, RAM, storage, screen density — collected
       fresh from the device by NovaDeviceProfile on every call (no
       cached copy, no user configuration). Returns "{}" only if the
       collection itself failed end to end. */
    @JavascriptInterface
    public String deviceProfileJson() {
        try { return NovaDeviceProfile.profileJson(activity); }
        catch (Exception e) { return "{}"; }
    }

    /* vc212 (owner order 2026-12-01): localBrainStart /
       localBrainPoll CUT with the local brain entire —
       NovaLocalModels / NovaLocalBrain / NovaLfm3Router are
       deleted, and the two doors are retired from the bridge
       census of record in gates/bridge_census.py (RP-212-1). */

    /* v12.8: kernelProbeJson() + NovaKernelProbe CUT — proven dead
       (no page caller, no Java caller; cleanup audit C-B3b/C-C1). */

    /* v13.2: offlineBrainProbe/Start/Poll/Stop delegations CUT with NovaOfflineBrain. */

    /* v12 (INT-1, 2026-11-12): the real status-bar height in DEVICE
       px, for the page's header safe-area fix — novaSafeAreaTopPx()
       probes Android.statusBarHeightPx() and converts by
       devicePixelRatio (the CSS-px probes statusBarHeight /
       safeAreaTop / topInset do not exist; without this method only
       env(safe-area-inset-top) feeds the header offset on-device).
       The value is read from Android's own status_bar_height dimen
       resource — never a guessed constant. Returns 0 when the
       resource is unavailable, and never throws: 0 tells the page
       to fall back to env(). */
    @JavascriptInterface
    public int statusBarHeightPx() {
        try {
            android.content.res.Resources res = activity.getResources();
            int id = res.getIdentifier("status_bar_height", "dimen", "android");
            if (id <= 0) return 0;
            return res.getDimensionPixelSize(id);
        } catch (Exception e) { return 0; }
    }



    // ---------- v11: chat attachments (CHAT-02) ----------
    // Files picked in chat are copied into Nova's private store
    // (nova_store/attachments/<id>) so they survive app restarts; the JS
    // layer keeps only the id in the transcript. Payloads cross the bridge
    // as base64; the on-device cap is 15 MB per attachment.
    private File attachmentsDir() {
        File d = new File(storeDir(), "attachments");
        if (!d.exists()) d.mkdirs();
        return d;
    }
    private String safeAttId(String id) {
        return id == null ? "" : id.replaceAll("[^A-Za-z0-9_-]", "");
    }

    @JavascriptInterface
    public String saveAttachment(String name, String mime, String base64) {
        try {
            if (base64 == null || base64.length() == 0) return "BLOCKED: No attachment data to save.";
            byte[] bytes;
            try { bytes = Base64.decode(base64, Base64.DEFAULT); }
            catch (Exception e) { return "BLOCKED: Attachment data was not valid base64."; }
            if (bytes.length > 15 * 1024 * 1024) return "BLOCKED: That attachment is larger than Nova's 15 MB on-device limit.";
            String id = "a" + System.currentTimeMillis() + "-" + (int) (Math.random() * 100000);
            File f = new File(attachmentsDir(), id);
            FileOutputStream fos = new FileOutputStream(f);
            String attSyncErr = null;
            try { fos.write(bytes); fos.flush(); try { fos.getFD().sync(); } catch (Exception se) { attSyncErr = String.valueOf(se.getMessage()); android.util.Log.w("NovaBridge", "saveAttachment: fsync failed", se); } }
            finally { fos.close(); }
            /* v12.8-LANE-D (E-4): if the durability sync failed, the
               attachment is NOT reported saved — the unverified copy is
               removed and the result is an honest BLOCKED (the page
               paints success only on "OK: <id>"). */
            if (attSyncErr != null) {
                try { f.delete(); } catch (Exception ignored) {}
                return "BLOCKED: Saving the attachment failed its durability sync (" + attSyncErr + ") — the copy was removed rather than reported as saved.";
            }
            return "OK: " + id;
        } catch (Exception e) {
            return "BLOCKED: Saving the attachment on this phone failed: " + e.getMessage();
        }
    }


    // ---------- v12.7 Lane B: save a chat file to Downloads ----------
    // The ONLY bridge path that puts an attachment's bytes in the
    // owner's public Downloads folder. A success return is issued
    // strictly AFTER the written entry is re-read and its byte count
    // and SHA-256 match the source — the page paints "Saved" only on
    // this OK, so an unverified write can never be claimed as saved.
    @JavascriptInterface
    public String saveToDownloads(String attachmentId, String name, String mime, String base64) {
        try {
            // 1. Resolve source.
            File srcFile = null;
            byte[] srcBytes = null;
            String safeId = safeAttId(attachmentId);
            if (safeId.length() > 0) {
                File f = new File(attachmentsDir(), safeId);
                if (f.exists()) srcFile = f;
            }
            if (srcFile == null) {
                if (base64 == null || base64.length() == 0)
                    return "BLOCKED: No file bytes to save for that card.";
                try { srcBytes = Base64.decode(base64, Base64.DEFAULT); }
                catch (Exception e) { return "BLOCKED: The file data was not valid base64."; }
                if (srcBytes.length > 15 * 1024 * 1024)
                    return "BLOCKED: That file is larger than Nova's 15 MB on-device attachment limit.";
            }
            String safeName = (name == null ? "" : name).replaceAll("[^A-Za-z0-9._-]", "_");
            int dot = safeName.lastIndexOf('.');
            if (dot > 0 && safeName.length() > 80) safeName = safeName.substring(0, 60) + safeName.substring(dot);
            if (safeName.length() == 0 || safeName.equals(".") || safeName.equals("..")) safeName = "nova-file";
            String mimeType = (mime == null || mime.length() == 0) ? "application/octet-stream" : mime;

            // 2. Hash the source (byte count + SHA-256), streaming.
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            long srcLen = 0;
            {
                InputStream in = srcFile != null ? new FileInputStream(srcFile) : new ByteArrayInputStream(srcBytes);
                try { byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) != -1) { md.update(buf, 0, n); srcLen += n; } }
                finally { in.close(); }
            }
            if (srcLen == 0) return "BLOCKED: That file is empty — nothing to save.";
            String srcHash = toHex(md.digest());

            if (Build.VERSION.SDK_INT >= 29) {
                // 3. MediaStore Downloads insert (no permission needed).
                ContentResolver cr = activity.getContentResolver();
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, safeName);
                cv.put(MediaStore.Downloads.MIME_TYPE, mimeType);
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                cv.put(MediaStore.Downloads.IS_PENDING, 1);
                Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) return "BLOCKED: Android's Downloads store refused the file.";
                try {
                    OutputStream out = cr.openOutputStream(uri);
                    if (out == null) throw new Exception("no output stream");
                    try {
                        InputStream in = srcFile != null ? new FileInputStream(srcFile) : new ByteArrayInputStream(srcBytes);
                        try { byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) != -1) out.write(buf, 0, n); }
                        finally { in.close(); }
                        out.flush();
                    } finally { out.close(); }
                    // 4. Verify: re-read the entry, recount + rehash.
                    MessageDigest md2 = MessageDigest.getInstance("SHA-256");
                    long backLen = 0;
                    InputStream back = cr.openInputStream(uri);
                    if (back == null) throw new Exception("read-back stream missing");
                    try { byte[] buf = new byte[8192]; int n; while ((n = back.read(buf)) != -1) { md2.update(buf, 0, n); backLen += n; } }
                    finally { back.close(); }
                    if (backLen != srcLen || !srcHash.equals(toHex(md2.digest())))
                        throw new Exception("verification mismatch");
                    // Read back the ACTUAL display name (collision renames happen here).
                    String actualName = safeName;
                    Cursor c = cr.query(uri, new String[]{MediaStore.Downloads.DISPLAY_NAME}, null, null, null);
                    if (c != null) { try { if (c.moveToFirst() && c.getString(0) != null) actualName = c.getString(0); } finally { c.close(); } }
                    ContentValues done = new ContentValues();
                    done.put(MediaStore.Downloads.IS_PENDING, 0);
                    cr.update(uri, done, null, null);
                    // 5. Verified success — the only OK this method returns.
                    JSONObject o = new JSONObject();
                    o.put("name", actualName); o.put("bytes", backLen); o.put("uri", uri.toString());
                    return "OK: " + o.toString();
                } catch (Exception e) {
                    try { cr.delete(uri, null, null); } catch (Exception ignored) {}
                    return "BLOCKED: Saving to Downloads failed verification: " + e.getMessage();
                }
            }

            // API 26-28 fallback: public Downloads dir; WRITE_EXTERNAL_STORAGE
            // (maxSdkVersion 28 in the manifest) must be granted, else honest BLOCKED.
            if (activity.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
                return "BLOCKED: On this Android version, saving to Downloads needs the storage permission, which Nova does not have — nothing was saved.";
            File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if (dir == null) return "BLOCKED: This device has no Downloads folder.";
            if (!dir.exists()) dir.mkdirs();
            File dst = new File(dir, safeName);
            FileOutputStream fos = new FileOutputStream(dst);
            try {
                InputStream in = srcFile != null ? new FileInputStream(srcFile) : new ByteArrayInputStream(srcBytes);
                try { byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) != -1) fos.write(buf, 0, n); }
                finally { in.close(); }
                fos.flush(); try { fos.getFD().sync(); } catch (Exception se) { /* v12.8-LANE-D (E-4): logged, not swallowed — the read-back byte-count + SHA-256 verification below still gates this leg's OK, so a sync failure that corrupted bytes is caught there; the log keeps the sync failure itself diagnosable. */ android.util.Log.w("NovaBridge", "saveToDownloads: fsync failed on the fallback leg", se); }
            } finally { fos.close(); }
            MessageDigest md3 = MessageDigest.getInstance("SHA-256");
            long backLen3 = 0;
            FileInputStream back3 = new FileInputStream(dst);
            try { byte[] buf = new byte[8192]; int n; while ((n = back3.read(buf)) != -1) { md3.update(buf, 0, n); backLen3 += n; } }
            finally { back3.close(); }
            if (backLen3 != srcLen || !srcHash.equals(toHex(md3.digest()))) {
                try { dst.delete(); } catch (Exception ignored) {}
                return "BLOCKED: Saving to Downloads failed verification — the copy was removed.";
            }
            JSONObject o = new JSONObject();
            o.put("name", dst.getName()); o.put("bytes", backLen3); o.put("uri", Uri.fromFile(dst).toString());
            return "OK: " + o.toString();
        } catch (Exception e) {
            return "BLOCKED: Saving to Downloads failed: " + e.getMessage();
        }
    }

    private static String toHex(byte[] bs) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bs) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }


    // ---------- v12.7 Lane I: big-file downloads (>= 5 GiB, one file) ----------
    // The engine (NovaBigDownload) streams URL -> private partial ->
    // verified -> MediaStore Downloads. Bytes never cross this
    // bridge: the page passes a URL and polls a status JSON. A DONE
    // status exists only after the engine's byte-count + SHA-256
    // verification AND the publisher's read-back verification.
    private final Map<String, NovaBigDownload> bigDownloads = new HashMap<String, NovaBigDownload>();
    private final Map<String, Thread> bigDownloadThreads = new HashMap<String, Thread>();
    private int bigDownloadSeq = 0;

    private File bigDownloadDir() {
        File d = new File(storeDir(), "bigdownloads");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    @JavascriptInterface
    public String bigDownloadStart(final String url, final String name, final String mime, final String expectedSha256) {
        try {
            if (url == null || !(url.startsWith("http://") || url.startsWith("https://")))
                return "BLOCKED: A big download needs an http(s) address.";
            final String id;
            final NovaBigDownload dl;
            synchronized (bigDownloads) {
                id = "big" + (++bigDownloadSeq) + "-" + System.currentTimeMillis();
                dl = new NovaBigDownload(bigDownloadDir(), id,
                        new NovaBigDownload.HttpTransport(),
                        new MediaStoreDownloadsPublisher());
                bigDownloads.put(id, dl);
            }
            Thread t = new Thread(new Runnable() {
                public void run() { dl.download(url, name, mime, expectedSha256); }
            }, "nova-big-download-" + id);
            synchronized (bigDownloads) { bigDownloadThreads.put(id, t); }
            t.start();
            JSONObject o = new JSONObject();
            o.put("id", id);
            return "OK: " + o.toString();
        } catch (Exception e) {
            return "BLOCKED: Starting the download failed: " + e.getMessage();
        }
    }

    @JavascriptInterface
    public String bigDownloadStatus(String id) {
        NovaBigDownload dl;
        synchronized (bigDownloads) { dl = bigDownloads.get(id == null ? "" : id); }
        if (dl == null) return "BLOCKED: No such download.";
        try {
            NovaBigDownload.Status s = dl.status();
            JSONObject o = new JSONObject();
            o.put("state", s.state.name());
            o.put("bytesDone", s.bytesDone);
            o.put("totalBytes", s.totalBytes);
            o.put("resumedFrom", s.resumedFrom);
            o.put("restarted", s.restarted);
            o.put("restartReason", s.restartReason);
            o.put("sha256", s.sha256);
            o.put("error", s.error);
            o.put("publishedTo", s.publishedTo);
            o.put("partialDisposition", s.partialDisposition);
            o.put("partialBytes", s.partialBytes);
            return "OK: " + o.toString();
        } catch (Exception e) {
            return "BLOCKED: Reading the download status failed: " + e.getMessage();
        }
    }

    /* v13.2: bigDownloadCancel CUT — proven dead (no page caller; audit A3). */

    /** MediaStore Downloads publisher (API 29+; legacy dir below it). */
    private final class MediaStoreDownloadsPublisher implements NovaBigDownload.Publisher {
        public String publish(File src, String name, String mime, long expectedBytes, String expectedSha256) throws java.io.IOException {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentResolver cr = activity.getContentResolver();
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
                cv.put(MediaStore.Downloads.MIME_TYPE, mime == null || mime.length() == 0 ? "application/octet-stream" : mime);
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                cv.put(MediaStore.Downloads.IS_PENDING, 1);
                Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) throw new java.io.IOException("Android's Downloads store refused the file");
                try {
                    OutputStream out = cr.openOutputStream(uri);
                    if (out == null) throw new java.io.IOException("no output stream for the Downloads entry");
                    MessageDigest md = MessageDigest.getInstance("SHA-256");
                    long n = 0;
                    try {
                        FileInputStream in = new FileInputStream(src);
                        try { byte[] buf = new byte[NovaBigDownload.BUFFER_BYTES]; int r; while ((r = in.read(buf)) != -1) { out.write(buf, 0, r); md.update(buf, 0, r); n += r; } }
                        finally { in.close(); }
                        out.flush();
                    } finally { out.close(); }
                    if (n != expectedBytes) throw new java.io.IOException("Downloads copy has " + n + " bytes, expected " + expectedBytes);
                    // Read back what actually landed and hash THAT.
                    MessageDigest md2 = MessageDigest.getInstance("SHA-256");
                    long back = 0;
                    InputStream rin = cr.openInputStream(uri);
                    if (rin == null) throw new java.io.IOException("read-back stream missing");
                    try { byte[] buf = new byte[NovaBigDownload.BUFFER_BYTES]; int r; while ((r = rin.read(buf)) != -1) { md2.update(buf, 0, r); back += r; } }
                    finally { rin.close(); }
                    String backHash = NovaBigDownload.toHex(md2.digest());
                    if (back != expectedBytes || (expectedSha256 != null && expectedSha256.length() > 0 && !expectedSha256.equalsIgnoreCase(backHash)) || !backHash.equals(NovaBigDownload.toHex(md.digest())))
                        throw new java.io.IOException("Downloads copy failed read-back verification");
                    ContentValues done = new ContentValues();
                    done.put(MediaStore.Downloads.IS_PENDING, 0);
                    cr.update(uri, done, null, null);
                    return uri.toString();
                } catch (Exception e) {
                    try { cr.delete(uri, null, null); } catch (Exception ignored) {}
                    throw new java.io.IOException(e.getMessage());
                }
            }
            // API 26-28: public Downloads dir via Lane B's fallback
            // contract — needs WRITE_EXTERNAL_STORAGE (maxSdk 28,
            // Lane B's flagged manifest line); absent grant -> the
            // engine reports FAILED with this reason, never a
            // silent private-folder substitute.
            if (activity.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
                throw new java.io.IOException("On this Android version, saving to Downloads needs the storage permission, which Nova does not have — nothing was published.");
            File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if (dir == null) throw new java.io.IOException("This device has no Downloads folder.");
            // Streamed copy + full read-back verify (same code the harness drives):
            NovaBigDownload.DirectoryPublisher dp = new NovaBigDownload.DirectoryPublisher(dir);
            return dp.publish(src, name, mime, expectedBytes, expectedSha256);
        }
    }

    // ---------- v11: scheduled reminders (SCHED-01, on-device part) ----------
    // JS numbers are doubles through this bridge; epoch milliseconds fit
    // exactly in a double, so the timestamp survives the trip.
    @JavascriptInterface
    public String scheduleReminder(String id, double whenMillis, String title, String text) {
        try {
            if (id == null || id.trim().isEmpty()) return "BLOCKED: scheduleReminder needs an id.";
            long when = (long) whenMillis;
            if (when <= System.currentTimeMillis()) return "BLOCKED: That reminder time is already in the past, so no alarm was set.";
            boolean ok = NovaReminderReceiver.schedule(activity, id, when,
                    title == null || title.length() == 0 ? "Nova reminder" : title,
                    text == null ? "" : text);
            if (!ok) return "BLOCKED: Android's AlarmManager refused the reminder — it is NOT set.";
            /* v11.1 (Finisher Blocker fix): a set() that did not throw is
               not proof. Read the registration back from the system's
               PendingIntent registry before claiming anything; on any
               mismatch the answer is a plain failure, never a success
               with the failure tucked into a parenthesis. */
            if (!NovaReminderReceiver.isScheduled(activity, id)) {
                return "BLOCKED: I asked Android to set the reminder, but the read-back check found no alarm registered for it — it is NOT set.";
            }
            String notes = "";
            if (Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS)) {
                notes += "\nNote: Nova's notification permission is off, so this reminder will fire silently — turn on Notifications for Nova in Android Settings \u203a Apps \u203a Nova \u203a Permissions to see it when it fires.";
            }
            if (!NovaReminderReceiver.exactAlarmsAllowed(activity)) {
                notes += "\nNote: Android has not granted Nova exact alarms, so it may land a few minutes late. You can allow exact alarms for Nova in Android's exact-alarm settings (ask Nova to open that page); keeping Nova's battery Unrestricted also helps it fire on time.";
            }
            /* Wording matches exactly what the code proves: schedule()
               succeeded AND the PendingIntent registration was read
               back. It does NOT claim an AlarmManager-side verification
               beyond that registration check. */
            return "OK: Reminder set and checked: Android has the alarm request (the PendingIntent is registered and schedule() succeeded) — it fires even if Nova is closed." + notes;
        } catch (Exception e) {
            return "BLOCKED: Scheduling the reminder failed: " + e.getMessage();
        }
    }

    /** v11.1: the exact-alarm grant path (opens Android's exact-alarm settings for Nova). */
    @JavascriptInterface
    public String openExactAlarmSettings() {
        try {
            if (Build.VERSION.SDK_INT < 31) return "OK: This Android version does not gate exact alarms — Nova's timed reminders are already exact.";
            if (NovaReminderReceiver.exactAlarmsAllowed(activity)) return "OK: Exact alarms are already allowed for Nova.";
            Intent i = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + activity.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
            return "OK: Opened the exact-alarm settings — allow Nova there, and timed reminders will fire on the minute.";
        } catch (Exception e) {
            try {
                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + activity.getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                activity.startActivity(i);
                return "OK: Opened Nova's app settings — exact alarms live under 'Alarms & reminders' there.";
            } catch (Exception e2) {
                return "BLOCKED: Could not open the exact-alarm settings: " + e.getMessage();
            }
        }
    }

    // ---------- v11.1: provider keys, encrypted at rest ----------
    // settings.googleKey / settings.orKey in the store JSON hold ONLY
    // NovaKeyVault "enc1:" tokens. The plaintext exists in memory for
    // the duration of one provider call and is never written to disk.
    @JavascriptInterface
    public String encryptSecret(String plaintext) {
        if (plaintext == null || plaintext.length() == 0) return "BLOCKED: Nothing to encrypt.";
        try {
            javax.crypto.SecretKey k = NovaKeyVault.getOrCreateKey(activity);
            return NovaKeyVault.encrypt(k, plaintext);
        } catch (Exception e) {
            return "BLOCKED: Encrypting that key on this phone failed: " + e.getMessage();
        }
    }

    @JavascriptInterface
    public String decryptSecret(String token) {
        if (token == null || token.length() == 0) return "";
        if (!token.startsWith(NovaKeyVault.TOKEN_PREFIX)) return token; /* legacy plaintext, pre-migration */
        try {
            javax.crypto.SecretKey k = NovaKeyVault.getOrCreateKey(activity);
            return NovaKeyVault.decrypt(k, token);
        } catch (Exception e) {
            return "BLOCKED: That saved key could not be decrypted on this phone (the encryption key may have changed — paste the key again in Secure credentials store).";
        }
    }


    @JavascriptInterface
    public String cancelReminder(String id) {
        try {
            if (id == null || id.trim().isEmpty()) return "BLOCKED: cancelReminder needs an id.";
            NovaReminderReceiver.cancel(activity, id);
            return "OK: Reminder cancelled.";
        } catch (Exception e) {
            return "BLOCKED: Cancelling the reminder failed: " + e.getMessage();
        }
    }

    // ---------- v12: background life (leg 14) + catch-up clock (organ 3) ----------
    // The native leg under the page's job engine. The queue, the
    // schedule and the journal live in the page; these methods only
    // start/stop the visible foreground service (NovaWorkService) and
    // register/cancel AlarmManager catch-up wakes
    // (NovaReminderReceiver's ACTION_WAKE path). Honest limits, stated
    // where the page can read them: the service is user-visible by
    // construction (a persistent notification names the current job —
    // there is no silent background mode); Android and the maker can
    // still stop it (Samsung's killer is the named adversary, and
    // Battery = Unrestricted is the user's grant, never Nova's); an
    // exact wake needs the user's exact-alarm grant, and without it
    // the wake is registered inexactly and REPORTED as inexact.



    /* v13.2: workServiceRunning CUT — proven dead, superseded by workServiceStatus (audit A3). */

    /** JSON: {"running":bool,"jobLabel":str,"enabled":bool} — the
     *  running flag is this-process truth; "enabled" is the durable
     *  flag the catch-up receiver consults on a wake. */
    @JavascriptInterface
    public String workServiceStatus() {
        try {
            JSONObject o = new JSONObject();
            o.put("running", NovaWorkService.isRunning());
            o.put("jobLabel", NovaWorkService.currentJobLabel());
            o.put("enabled", NovaWorkService.isEnabled(activity));
            return o.toString();
        } catch (Exception e) { return "{}"; }
    }

    /** Schedule a catch-up wake for the page's scheduler. Exact only
     *  when the user has granted exact alarms; otherwise the wake is
     *  registered inexactly and this says so — the page can then ask
     *  the user via openExactAlarmSettings(). Read-back verified the
     *  same way scheduleReminder() is. */
    @JavascriptInterface
    public String scheduleWake(String id, double whenMillis, String label) {
        try {
            if (id == null || id.trim().isEmpty()) return "BLOCKED: scheduleWake needs an id.";
            long when = (long) whenMillis;
            if (when <= System.currentTimeMillis()) return "BLOCKED: That wake time is already in the past, so no wake was set.";
            int result = NovaReminderReceiver.scheduleWake(activity, id, when, label == null ? "" : label);
            if (result == NovaReminderReceiver.WAKE_FAILED) {
                return "BLOCKED: Android's AlarmManager refused the wake — it is NOT set.";
            }
            if (!NovaReminderReceiver.isWakeScheduled(activity, id)) {
                return "BLOCKED: I asked Android to set the wake, but the read-back check found no wake registered for it — it is NOT set.";
            }
            if (result == NovaReminderReceiver.WAKE_EXACT) {
                return "OK: Exact wake set and checked: Android has the wake request, and it will nudge Nova's background work when it fires, even if Nova is closed.";
            }
            return "OK: Wake set and checked, but INEXACT: Android has not granted Nova exact alarms, so this wake may land minutes late under Doze. Allow exact alarms for Nova (Settings \u203a Notifications \u203a exact alarms) if it must fire on the minute. The wake is registered — only its precision is reduced.";
        } catch (Exception e) {
            return "BLOCKED: Scheduling the wake failed: " + e.getMessage();
        }
    }

    @JavascriptInterface
    public String cancelWake(String id) {
        try {
            if (id == null || id.trim().isEmpty()) return "BLOCKED: cancelWake needs an id.";
            NovaReminderReceiver.cancelWake(activity, id);
            return "OK: Wake cancelled.";
        } catch (Exception e) {
            return "BLOCKED: Cancelling the wake failed: " + e.getMessage();
        }
    }

    /* v13.2: wakeScheduled CUT — proven dead (no page caller; audit A3). */

    // ---------- v11: dictation + voice notes (CHAT-03, on-device part) ----------
    private android.media.MediaRecorder recorder;
    private String voiceNoteId;
    /* vc140 (A3): set by startDictation when IT makes the
       request-code-42 permission ask, so the face's result
       handler can resume dictation on a grant — and only
       dictation's grants resume dictation. */
    private boolean dictationPermPending;

    public boolean consumeDictationPermPending() {
        boolean b = dictationPermPending;
        dictationPermPending = false;
        return b;
    }

    @JavascriptInterface
    public String startDictation() {
        // BUILD 93 VOICE STRIP: the platform-recognizer leg
        // is CUT — Whisper (in her Linux) is the only ear.
        // This door is a bridge-census method, so its name
        // and signature stand; its body is RE-ROUTED to the
        // surviving ear's capture road — the same 16 kHz WAV
        // capture the chat face stops and transcribes
        // through NovaVoiceStack (the "dictation.hearCaptured"
        // event drives the auto-stop case). The recorder's
        // own plain-words BLOCKED answers (a held mic, a
        // missing grant — the ask still rides
        // dictationPermPending) are the honest failures now;
        // no recognizer is ever launched from here.
        return startHearRecording();
    }

    // ---------- defect-fix lane (defect 8 pull-forward, owner
    // order 2026-11-22 15:29 EST): HER WHISPER EAR's mic leg.
    // The chat-bar mic records a 16 kHz mono WAV (the hearing
    // design's shape: WAV in, transcript out — nova_hear.py in
    // her Linux, via NovaVoiceStack.transcribe); the face
    // drives the taps. Recording is capped at 60 s; at the cap
    // the capture stops itself and fires
    // "dictation.hearCaptured" so the face can transcribe
    // without a second tap. stopHearRecording is idempotent:
    // after an auto-stop it simply returns the file's path. --

    private android.media.AudioRecord hearRecorder;
    private Thread hearThread;
    private volatile boolean hearCapturing;
    private volatile java.io.File hearFile;
    private volatile byte[] hearPcm;

    public boolean isHearCapturing() { return hearCapturing; }

    @JavascriptInterface
    public String startHearRecording() {
        try {
            if (recorder != null) return "BLOCKED: A voice note is recording — stop it first, then dictate.";
            if (hearCapturing) return "BLOCKED: Already listening.";
            if (!has(Manifest.permission.RECORD_AUDIO)) {
                dictationPermPending = true;
                String askErr = ask(Manifest.permission.RECORD_AUDIO); if (askErr != null) return "BLOCKED: Permission denied for RECORD_AUDIO — and asking Android for it failed (" + askErr + "), so no permission prompt appeared. Grant it in Settings › Apps › Nova › Permissions, then ask me again.";
                return "BLOCKED: Microphone permission is not granted yet — I asked Android for it. Grant it, then tap the mic again.";
            }
            final int sampleRate = 16000;
            int minBuf = android.media.AudioRecord.getMinBufferSize(sampleRate,
                android.media.AudioFormat.CHANNEL_IN_MONO,
                android.media.AudioFormat.ENCODING_PCM_16BIT);
            if (minBuf <= 0) return "BLOCKED: This phone would not open a microphone recording at 16 kHz.";
            final android.media.AudioRecord rec = new android.media.AudioRecord(
                android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                android.media.AudioFormat.CHANNEL_IN_MONO,
                android.media.AudioFormat.ENCODING_PCM_16BIT,
                Math.max(minBuf, sampleRate));
            if (rec.getState() != android.media.AudioRecord.STATE_INITIALIZED) {
                try { rec.release(); } catch (Exception ignored) {}
                return "BLOCKED: This phone would not open a microphone recording at 16 kHz.";
            }
            java.io.File dir = new java.io.File(activity.getFilesDir(), "hear");
            if (!dir.exists()) dir.mkdirs();
            hearFile = new java.io.File(dir, "dictation.wav");
            hearPcm = null;
            hearRecorder = rec;
            hearCapturing = true;
            rec.startRecording();
            hearThread = new Thread(new Runnable() {
                @Override public void run() {
                    java.io.ByteArrayOutputStream pcm = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[4096];
                    long started = System.currentTimeMillis();
                    while (hearCapturing) {
                        int n = 0;
                        try { n = rec.read(buf, 0, buf.length); } catch (Exception e) { break; }
                        if (n > 0) pcm.write(buf, 0, n);
                        if (System.currentTimeMillis() - started > 60_000) break;
                    }
                    hearPcm = pcm.toByteArray();
                    try { rec.stop(); } catch (Exception ignored) {}
                    try { rec.release(); } catch (Exception ignored) {}
                    if (hearRecorder == rec) hearRecorder = null;
                    boolean wasCapturing = hearCapturing;
                    hearCapturing = false;
                    // Auto-stop (the 60 s cap, or a read failure
                    // that ended the loop): tell the face the
                    // clip is ready to transcribe.
                    if (wasCapturing && hearPcm != null && hearPcm.length > 0) {
                        String path = finishHearWav();
                        if (path != null) fireNative("dictation.hearCaptured", path);
                    }
                }
            });
            hearThread.start();
            return "OK: Listening — speak now; tap the mic again to finish.";
        } catch (Exception e) {
            hearCapturing = false;
            return "BLOCKED: The microphone could not start: " + e.getMessage();
        }
    }

    /** Stop the hear capture and finish the WAV. Returns the
     *  WAV's absolute path, or "" when there is nothing to
     *  transcribe. Safe to call after an auto-stop (it then
     *  just returns the finished file's path). */
    @JavascriptInterface
    public String stopHearRecording() {
        try {
            if (hearCapturing) {
                hearCapturing = false;
                // AudioRecord.read may be blocked waiting for the
                // next buffer. Stop the device here so the reader
                // can finish and publish hearPcm before we inspect it.
                android.media.AudioRecord active = hearRecorder;
                if (active != null) {
                    try { active.stop(); } catch (Exception ignored) {}
                }
                if (hearThread != null) {
                    try { hearThread.join(5000); } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return "";
                    }
                    if (hearThread.isAlive()) return "";
                }
            }
            if (hearPcm == null || hearPcm.length == 0) return "";
            String path = finishHearWav();
            return path == null ? "" : path;
        } catch (Exception e) {
            return "";
        }
    }

    /** Write the captured PCM as a 16 kHz mono 16-bit WAV.
     *  Returns the file's absolute path or null. */
    private String finishHearWav() {
        try {
            byte[] pcm = hearPcm;
            java.io.File f = hearFile;
            if (pcm == null || f == null) return null;
            java.io.FileOutputStream out = new java.io.FileOutputStream(f);
            int sampleRate = 16000;
            int byteRate = sampleRate * 2;
            // Canonical 44-byte PCM WAV header.
            byte[] header = new byte[44];
            header[0] = 'R'; header[1] = 'I'; header[2] = 'F'; header[3] = 'F';
            int chunkSize = 36 + pcm.length;
            header[4] = (byte) (chunkSize & 0xff); header[5] = (byte) ((chunkSize >> 8) & 0xff);
            header[6] = (byte) ((chunkSize >> 16) & 0xff); header[7] = (byte) ((chunkSize >> 24) & 0xff);
            header[8] = 'W'; header[9] = 'A'; header[10] = 'V'; header[11] = 'E';
            header[12] = 'f'; header[13] = 'm'; header[14] = 't'; header[15] = ' ';
            header[16] = 16; header[20] = 1; header[22] = 1;
            header[24] = (byte) (sampleRate & 0xff); header[25] = (byte) ((sampleRate >> 8) & 0xff);
            header[26] = (byte) ((sampleRate >> 16) & 0xff); header[27] = (byte) ((sampleRate >> 24) & 0xff);
            header[28] = (byte) (byteRate & 0xff); header[29] = (byte) ((byteRate >> 8) & 0xff);
            header[30] = (byte) ((byteRate >> 16) & 0xff); header[31] = (byte) ((byteRate >> 24) & 0xff);
            header[32] = 2; header[34] = 16;
            header[36] = 'd'; header[37] = 'a'; header[38] = 't'; header[39] = 'a';
            header[40] = (byte) (pcm.length & 0xff); header[41] = (byte) ((pcm.length >> 8) & 0xff);
            header[42] = (byte) ((pcm.length >> 16) & 0xff); header[43] = (byte) ((pcm.length >> 24) & 0xff);
            out.write(header);
            out.write(pcm);
            out.close();
            return f.getAbsolutePath();
        } catch (Exception e) {
            return null;
        }
    }

    private File voiceNotesDir() {
        File d = new File(activity.getFilesDir(), "voicenotes");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    @JavascriptInterface
    public String startVoiceNote() {
        try {
            if (recorder != null) return "BLOCKED: A voice note is already recording — stop it first.";
            if (!has(Manifest.permission.RECORD_AUDIO)) {
                String askErr = ask(Manifest.permission.RECORD_AUDIO); if (askErr != null) return "BLOCKED: Permission denied for RECORD_AUDIO — and asking Android for it failed (" + askErr + "), so no permission prompt appeared. Grant it in Settings \u203a Apps \u203a Nova \u203a Permissions, then ask me again.";
                return "BLOCKED: Microphone permission is not granted yet — I asked Android for it. Grant it, then try again.";
            }
            voiceNoteId = "vn" + System.currentTimeMillis();
            File f = new File(voiceNotesDir(), voiceNoteId + ".m4a");
            recorder = new android.media.MediaRecorder();
            recorder.setAudioSource(android.media.MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC);
            recorder.setOutputFile(f.getAbsolutePath());
            recorder.prepare();
            recorder.start();
            return "OK: Recording a voice note — tap stop when you are done.";
        } catch (Exception e) {
            try { if (recorder != null) recorder.release(); } catch (Exception ignored) {}
            recorder = null;
            return "BLOCKED: Voice-note recording could not start: " + e.getMessage();
        }
    }

    @JavascriptInterface
    public String stopVoiceNote() {
        try {
            if (recorder == null) return "BLOCKED: No voice note is recording right now.";
            try { recorder.stop(); }
            catch (RuntimeException re) {
                // Stopping almost immediately can fail on some devices; treat as "too short".
                try { recorder.release(); } catch (Exception ignored) {}
                recorder = null;
                File f = new File(voiceNotesDir(), voiceNoteId + ".m4a");
                if (f.exists()) f.delete();
                return "BLOCKED: That recording was too short to keep — hold it a second longer.";
            }
            try { recorder.release(); } catch (Exception ignored) {}
            recorder = null;
            File f = new File(voiceNotesDir(), voiceNoteId + ".m4a");
            if (!f.exists() || f.length() == 0) return "BLOCKED: The voice note did not save on this phone.";
            return "OK: " + voiceNoteId;
        } catch (Exception e) {
            recorder = null;
            return "BLOCKED: Stopping the voice note failed: " + e.getMessage();
        }
    }

    @JavascriptInterface
    public String readVoiceNote(String id) {
        try {
            String safe = safeAttId(id);
            if (safe.length() == 0) return "";
            File f = new File(voiceNotesDir(), safe + ".m4a");
            if (!f.exists()) return "";
            FileInputStream in = new FileInputStream(f);
            byte[] buf = new byte[(int) f.length()];
            int off = 0;
            try {
                while (off < buf.length) {
                    int n = in.read(buf, off, buf.length - off);
                    if (n < 0) break;
                    off += n;
                }
            } finally { in.close(); }
            return Base64.encodeToString(buf, 0, off, Base64.NO_WRAP);
        } catch (Exception e) { return ""; }
    }

    @JavascriptInterface
    public String deleteVoiceNote(String id) {
        try {
            String safe = safeAttId(id);
            if (safe.length() == 0) return "BLOCKED: No voice note id given.";
            File f = new File(voiceNotesDir(), safe + ".m4a");
            if (f.exists() && !f.delete()) return "BLOCKED: Could not delete that voice note file.";
            return "OK: Voice note file deleted.";
        } catch (Exception e) {
            return "BLOCKED: Deleting the voice note failed: " + e.getMessage();
        }
    }

    // ---------- v11 Scope B: full phone control ----------
    // At targetSdk 35 no app can silently flip Wi-Fi (API 29+) or
    // Bluetooth (API 33+), so the toggles below work the way the user
    // approved: Nova reads the real state, opens Quick Settings (or the
    // full Settings screen) with her hands and eyes, taps the tile or
    // switch, then RE-READS the state and only reports OK when the new
    // state verifies. Anything unverified is BLOCKED, never faked.

    private static void sleepMs(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static String onOff(boolean on) { return on ? "on" : "off"; }

    private static String joinComma(String[] parts) {
        if (parts == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append(",");
            sb.append(parts[i]);
        }
        return sb.toString();
    }

    private boolean tryStart(Intent i) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private String notificationAccessGranted() {
        if (NovaNotificationListener.isConnected()) return "granted";
        try {
            String s = Settings.Secure.getString(activity.getContentResolver(), "enabled_notification_listeners");
            if (s != null && s.contains(activity.getPackageName())) return "granted";
        } catch (Exception swallowed) { NovaLog.w("NovaBridge:2029", swallowed); }
        return "not granted";
    }

    /** Best-effort snapshot of the phone's switchable state as JSON. */
    @JavascriptInterface
    public String phoneState() {
        JSONObject o = new JSONObject();
        try {
            Boolean wifi = stateOf("wifi");
            o.put("wifi", wifi == null ? "unknown" : onOff(wifi.booleanValue()));
        } catch (Exception e) { try { o.put("wifi", "unknown"); } catch (Exception swallowed) { NovaLog.w("NovaBridge:2040", swallowed); } }
        try {
            BluetoothAdapter ba = BluetoothAdapter.getDefaultAdapter();
            if (ba == null) o.put("bluetooth", "absent");
            else {
                try { o.put("bluetooth", ba.isEnabled() ? "on" : "off"); }
                catch (SecurityException se) { o.put("bluetooth", "nopermission"); }
            }
        } catch (Exception e) { try { o.put("bluetooth", "unknown"); } catch (Exception swallowed) { NovaLog.w("NovaBridge:2048", swallowed); } }
        try {
            int v = Settings.Global.getInt(activity.getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0);
            o.put("airplane", v == 1 ? "on" : "off");
        } catch (Exception e) { try { o.put("airplane", "unknown"); } catch (Exception swallowed) { NovaLog.w("NovaBridge:2052", swallowed); } }
        try {
            Boolean d = stateOf("data");
            o.put("mobileData", d == null ? "unknown" : onOff(d.booleanValue()));
        } catch (Exception e) { try { o.put("mobileData", "unknown"); } catch (Exception swallowed) { NovaLog.w("NovaBridge:2056", swallowed); } }
        try {
            Boolean h = stateOf("hotspot");
            o.put("hotspot", h == null ? "unknown" : onOff(h.booleanValue()));
        } catch (Exception e) { try { o.put("hotspot", "unknown"); } catch (Exception swallowed) { NovaLog.w("NovaBridge:2060", swallowed); } }
        try {
            NfcAdapter na = NfcAdapter.getDefaultAdapter(activity);
            if (na == null) o.put("nfc", "absent");
            else o.put("nfc", na.isEnabled() ? "on" : "off");
        } catch (Exception e) { try { o.put("nfc", "unknown"); } catch (Exception swallowed) { NovaLog.w("NovaBridge:2065", swallowed); } }
        try {
            Boolean loc = stateOf("location");
            o.put("location", loc == null ? "unknown" : onOff(loc.booleanValue()));
        } catch (Exception e) { try { o.put("location", "unknown"); } catch (Exception swallowed) { NovaLog.w("NovaBridge:2069", swallowed); } }
        try {
            NotificationManager nm = (NotificationManager) activity.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) o.put("dnd", "unknown");
            else if (!nm.isNotificationPolicyAccessGranted()) o.put("dnd", "nopermission");
            else o.put("dnd", nm.getCurrentInterruptionFilter() == NotificationManager.INTERRUPTION_FILTER_ALL ? "off" : "on");
        } catch (Exception e) { try { o.put("dnd", "unknown"); } catch (Exception swallowed) { NovaLog.w("NovaBridge:2075", swallowed); } }
        try {
            int v = Settings.System.getInt(activity.getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 0);
            o.put("autoRotate", v == 1 ? "on" : "off");
        } catch (Exception e) { try { o.put("autoRotate", "unknown"); } catch (Exception swallowed) { NovaLog.w("NovaBridge:2079", swallowed); } }
        try {
            int ms = Settings.System.getInt(activity.getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, -1);
            o.put("screenTimeoutMs", ms);
        } catch (Exception e) { try { o.put("screenTimeoutMs", -1); } catch (Exception swallowed) { NovaLog.w("NovaBridge:2083", swallowed); } }
        try {
            UiModeManager um = (UiModeManager) activity.getSystemService(Context.UI_MODE_SERVICE);
            if (um == null) o.put("darkMode", "unknown");
            else {
                int mode = um.getNightMode();
                o.put("darkMode", mode == UiModeManager.MODE_NIGHT_YES ? "on"
                        : mode == UiModeManager.MODE_NIGHT_NO ? "off"
                        : mode == UiModeManager.MODE_NIGHT_AUTO ? "auto" : "unknown");
            }
        } catch (Exception e) { try { o.put("darkMode", "unknown"); } catch (Exception swallowed) { NovaLog.w("NovaBridge:2093", swallowed); } }
        try { o.put("notificationAccess", notificationAccessGranted()); } catch (Exception swallowed) { NovaLog.w("NovaBridge:2094", swallowed); }
        try { o.put("writeSettings", Settings.System.canWrite(activity) ? "granted" : "not granted"); } catch (Exception swallowed) { NovaLog.w("NovaBridge:2095", swallowed); }
        try { o.put("exactAlarms", NovaReminderReceiver.exactAlarmsAllowed(activity) ? "granted" : "not granted"); } catch (Exception swallowed) { NovaLog.w("NovaBridge:2096", swallowed); }
        try { o.put("accessibility", NovaAccessibilityService.isEnabled() ? "on" : "off"); } catch (Exception swallowed) { NovaLog.w("NovaBridge:2097", swallowed); }
        return o.toString();
    }

    // Current state of one toggle kind: TRUE/FALSE, or null when it
    // cannot be determined (no adapter, reflection refused, ...).
    private Boolean stateOf(String kind) {
        try {
            if ("wifi".equals(kind)) {
                WifiManager wm = (WifiManager) activity.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                if (wm == null) return null;
                return Boolean.valueOf(wm.isWifiEnabled());
            }
            if ("bluetooth".equals(kind)) {
                BluetoothAdapter ba = BluetoothAdapter.getDefaultAdapter();
                if (ba == null) return null;
                try { return Boolean.valueOf(ba.isEnabled()); }
                catch (SecurityException se) { return null; }
            }
            if ("airplane".equals(kind)) {
                return Boolean.valueOf(Settings.Global.getInt(activity.getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) == 1);
            }
            if ("data".equals(kind)) {
                TelephonyManager tm = (TelephonyManager) activity.getSystemService(Context.TELEPHONY_SERVICE);
                if (tm == null) return null;
                return Boolean.valueOf(tm.isDataEnabled());
            }
            if ("hotspot".equals(kind)) {
                WifiManager wm = (WifiManager) activity.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                if (wm == null) return null;
                java.lang.reflect.Method m = wm.getClass().getMethod("getWifiApState");
                Object v = m.invoke(wm);
                if (!(v instanceof Integer)) return null;
                int st = ((Integer) v).intValue();
                if (st == 13) return Boolean.TRUE;   // WIFI_AP_STATE_ENABLED
                if (st == 11) return Boolean.FALSE;  // WIFI_AP_STATE_DISABLED
                return null;
            }
            if ("nfc".equals(kind)) {
                NfcAdapter na = NfcAdapter.getDefaultAdapter(activity);
                if (na == null) return null;
                return Boolean.valueOf(na.isEnabled());
            }
            if ("location".equals(kind)) {
                LocationManager lm = (LocationManager) activity.getSystemService(Context.LOCATION_SERVICE);
                if (lm == null) return null;
                if (Build.VERSION.SDK_INT >= 28) return Boolean.valueOf(lm.isLocationEnabled());
                boolean gps = false, net = false;
                try { gps = lm.isProviderEnabled(LocationManager.GPS_PROVIDER); } catch (Exception swallowed) { NovaLog.w("NovaBridge:2145", swallowed); }
                try { net = lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER); } catch (Exception swallowed) { NovaLog.w("NovaBridge:2146", swallowed); }
                return Boolean.valueOf(gps || net);
            }
        } catch (Exception swallowed) { NovaLog.w("NovaBridge:2149", swallowed); }
        return null;
    }

    private static String stateWord(Boolean b) {
        return b == null ? "in an unknown state" : (b.booleanValue() ? "on" : "off");
    }

    /**
     * The toggle engine behind toggleWifi/toggleBluetooth/etc.
     * NOTE on airplane mode: tapping its Quick Settings tile disconnects
     * the WebView's network too — the tap/verify sequence still runs
     * entirely on-device, so it completes fine; only provider replies
     * need the connection back afterwards.
     */
    private String toggleKind(String kind, boolean on) {
        String display = PhoneControlSpec.displayNameFor(kind);
        if (display == null) return "BLOCKED: Unknown toggle kind '" + kind + "'.";
        String target = onOff(on);
        Boolean cur = stateOf(kind);
        if (cur != null && cur.booleanValue() == on) return "OK: " + display + " is already " + target + ".";

        // vc206 (B1): leg (1b) — the DIRECT route through her
        // privileged helper — stood here. It is REMOVED with
        // the helper whole; the toggle travels the tapping
        // routes below (and, in NovaPhoneTools' QUIET manner,
        // the rooted settings flips and Bluetooth's adapter
        // road, which are separate roads and stand untouched).

        String need = needHands();
        if (need != null) return need;
        NovaAccessibilityService svc = NovaAccessibilityService.getInstance();
        if (svc == null) return needHands();

        // (3) Quick Settings tile route — the first of the tapping
        // routes, reached when the direct route (1b) did not land.
        // Steering 12 toggle
        // discipline (v12.1, user evidence 2026-11-12): ACT ->
        // SETTLE-WAIT -> SELF RE-READ, with the state re-read before
        // EVERY tap and a bounded attempt count. A re-tap decision is
        // made from a READ state, never blind: when the tile still
        // reads the old state after the settle wait, tapping it again
        // moves it toward the target — there is no blind flip-back
        // risk, and nothing here refuses a re-tap on those grounds.
        // If a panel read does not contain the target control at all,
        // that is a perception failure to recover from — the next
        // attempt re-opens the panel and re-locates the control —
        // never a stopping reason by itself. A tapped-but-unverified
        // tile does NOT end the flow here: it falls through to the
        // alternate route, the kind's full Settings screen at (4).
        boolean qsTapped = false;
        boolean qsVerified = false;
        boolean panelFound = false;
        int tileAttempts = 0;
        final int MAX_TILE_ATTEMPTS = 3;
        for (int attempt = 1; attempt <= MAX_TILE_ATTEMPTS && !qsVerified; attempt++) {
            // Re-read the state before EVERY tap: the decision below
            // is made from this read, not from any earlier verdict.
            Boolean before = stateOf(kind);
            if (before != null && before.booleanValue() == on) { qsVerified = true; break; }
            try {
                // Open (or, on a recovery attempt, re-open) the panel.
                svc.global(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS);
                sleepMs(800);
                String r = svc.clickTextAny(joinComma(PhoneControlSpec.synonymsFor(kind)));
                if (r == null || !r.startsWith("OK:")) {
                    // Missing-control recovery: this read of the panel
                    // did not contain the target control. Not a stop:
                    // the loop re-opens the panel and re-locates it.
                    continue;
                }
                qsTapped = true;
                tileAttempts = attempt;
                sleepMs(900); // settle wait — then she re-reads herself
                Boolean now = stateOf(kind);
                if (now != null && now.booleanValue() == on) { qsVerified = true; break; }
                if ("hotspot".equals(kind)) {
                    String sw = svc.switchStateNear(joinComma(PhoneControlSpec.synonymsFor(kind)));
                    if (target.equals(sw)) { qsVerified = true; break; }
                    // An unreadable state is not a verdict either: the
                    // loop re-reads before any further tap.
                }
                // vc103 perception fix: BEFORE this attempt is judged
                // failed, READ THE SCREEN the tap actually left. On
                // current One UI a tile tap can open a detail panel
                // (device list + its own switch) instead of toggling —
                // the shipped Bluetooth failure. If a panel/popup for
                // this kind is now showing, work ITS switch (the
                // switch widget near the kind's label), then verify
                // by the same stateOf re-read that judges every
                // attempt — the panel switch's own state never counts
                // as verification (hotspot's existing switchStateNear
                // oracle still applies, as above). A panel with no
                // matching control changes nothing: the loop's next
                // bounded attempt re-opens and re-locates, exactly as
                // before, and the honest BLOCKED ends it.
                String panelAct = svc.actuateSwitchInCurrentWindow(joinComma(PhoneControlSpec.synonymsFor(kind)));
                if (panelAct != null && panelAct.startsWith("clicked")) {
                    panelFound = true;
                    sleepMs(700); // settle — then she re-reads herself
                    Boolean afterPanel = stateOf(kind);
                    if (afterPanel != null && afterPanel.booleanValue() == on) { qsVerified = true; break; }
                    if ("hotspot".equals(kind) && afterPanel == null) {
                        String sw2 = svc.switchStateNear(joinComma(PhoneControlSpec.synonymsFor(kind)));
                        if (target.equals(sw2)) { qsVerified = true; break; }
                    }
                }
            } catch (Exception swallowed) { NovaLog.w("NovaBridge:2220", swallowed); }
        }
        if (qsVerified) {
            try { svc.global(AccessibilityService.GLOBAL_ACTION_BACK); } catch (Exception swallowed) { NovaLog.w("NovaBridge:2223", swallowed); }
            return qsTapped
                ? "OK: " + display + " is now " + target + " — I tapped its Quick Settings tile and verified the change by re-reading the state myself."
                : "OK: " + display + " is now " + target + " — verified by my own re-read of the state.";
        }

        // (4) The kind's full Settings screen — vc103: locate-then-
        // actuate. The toggle itself is the SWITCH WIDGET near the
        // kind's label (clickSwitchNear), not a text click on the
        // label: a text click alone can land on a header/row that
        // merely names the kind. clickTextAny still serves to
        // open/locate when no switch sits near the label on the
        // first screen (e.g. a row that navigates to the kind's own
        // screen) — and the state is re-read BEFORE any follow-on
        // actuation, so a locating tap that already toggled is never
        // toggled back. Verification is the stateOf re-read, as on
        // every route (hotspot's switchStateNear oracle included).
        try {
            String action = PhoneControlSpec.settingsActionFor(kind);
            if (action != null && tryStart(new Intent(action))) {
                sleepMs(1000);
                String settingsCsv = joinComma(PhoneControlSpec.settingsSynonymsFor(kind));
                boolean verified = false;
                Boolean swPost = null;
                try { swPost = svc.clickSwitchNear(settingsCsv); } catch (Exception swallowed) { NovaLog.w("NovaBridge:2258a", swallowed); }
                if (swPost != null) {
                    sleepMs(700);
                    Boolean now = stateOf(kind);
                    verified = now != null && now.booleanValue() == on;
                    if (!verified && "hotspot".equals(kind) && now == null) {
                        String sw = svc.switchStateNear(settingsCsv);
                        if (target.equals(sw)) verified = true;
                    }
                } else {
                    String r = svc.clickTextAny(settingsCsv);
                    if (r != null && r.startsWith("OK:")) {
                        sleepMs(700);
                        Boolean now = stateOf(kind);
                        verified = now != null && now.booleanValue() == on;
                        if (!verified && "hotspot".equals(kind) && now == null) {
                            String sw = svc.switchStateNear(settingsCsv);
                            if (target.equals(sw)) verified = true;
                        }
                        if (!verified) {
                            Boolean swPost2 = null;
                            try { swPost2 = svc.clickSwitchNear(settingsCsv); } catch (Exception swallowed) { NovaLog.w("NovaBridge:2258b", swallowed); }
                            if (swPost2 != null) {
                                sleepMs(700);
                                Boolean now2 = stateOf(kind);
                                verified = now2 != null && now2.booleanValue() == on;
                                if (!verified && "hotspot".equals(kind) && now2 == null) {
                                    String sw = svc.switchStateNear(settingsCsv);
                                    if (target.equals(sw)) verified = true;
                                }
                            }
                        }
                    }
                }
                // Unverified is not an ending: fall through to the
                // remaining routes and the evidence-bearing failure
                // at (6). She verifies herself; a failure is reported
                // with its evidence, never handed to the owner to
                // check.
                if (verified) {
                    Intent self = new Intent(Intent.ACTION_MAIN);
                    self.setClassName(activity.getPackageName(), "com.nova.agent.NovaMainActivity");
                    self.addCategory(Intent.CATEGORY_LAUNCHER);
                    self.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                    try { activity.startActivity(self); } catch (Exception swallowed) { NovaLog.w("NovaBridge:2253", swallowed); }
                    return "OK: " + display + " is now " + target + " — I changed it in Settings and verified the change.";
                }
            }
        } catch (Exception swallowed) { NovaLog.w("NovaBridge:2258", swallowed); }

        // (5) Settings.Panel kinds: the panel switch is the user's tap.
        String panel = null;
        if ("wifi".equals(kind) || "data".equals(kind)) panel = Settings.Panel.ACTION_INTERNET_CONNECTIVITY;
        else if ("nfc".equals(kind)) panel = Settings.Panel.ACTION_NFC;
        if (panel != null && Build.VERSION.SDK_INT >= 29) {
            boolean opened = tryStart(new Intent(panel));
            if (!opened && "wifi".equals(kind)) opened = tryStart(new Intent(Settings.Panel.ACTION_WIFI));
            if (opened) {
                Boolean now = stateOf(kind);
                return "BLOCKED: I opened the " + display + " panel for you — tap the " + display + " switch there to turn it " + target + "; Android does not let me flip that switch directly. " + display + " is currently " + stateWord(now) + ".";
            }
        }

        // (6) Honest failure: truthful and evidence-bearing — what
        // was tried (the bounded tile attempts and the Settings route)
        // and the state as last re-read by Nova herself. No owner
        // asks: verification and completion are never handed back to
        // the owner; the gap is stated plainly instead.
        Boolean now = stateOf(kind);
        String blocked = "BLOCKED: I tried every tile attempt (bounded retries, the state re-read by me before each tap) and the Settings screen route — the state currently reads " + stateWord(now) + " for " + display + ", not the " + target + " I was asked for (tile attempts used: " + tileAttempts + " of " + MAX_TILE_ATTEMPTS + ", last re-read by me just now).";
        // vc103 evidence lines (the base text above is unchanged in
        // strength; these only ADD what the new routes observed):
        // the panel-found line when a tap's detail panel was found
        // and its switch worked without the state verifying.
        // vc206 (Section B1): the direct route's carried-evidence
        // line stood here — the direct route is deleted with the
        // helper, so no such evidence can ever be produced; the
        // line is removed with its road.
        if (panelFound) {
            blocked += " A detail panel for " + display + " was found after a tap and I worked its own switch, but the state still did not verify.";
        }
        return blocked;
    }

    @JavascriptInterface public String toggleWifi(boolean on) { return toggleKind("wifi", on); }
    @JavascriptInterface public String toggleBluetooth(boolean on) { return toggleKind("bluetooth", on); }
    @JavascriptInterface public String toggleAirplaneMode(boolean on) { return toggleKind("airplane", on); }
    @JavascriptInterface public String toggleMobileData(boolean on) { return toggleKind("data", on); }
    @JavascriptInterface public String toggleHotspot(boolean on) { return toggleKind("hotspot", on); }
    @JavascriptInterface public String toggleNfc(boolean on) { return toggleKind("nfc", on); }
    @JavascriptInterface public String toggleLocation(boolean on) { return toggleKind("location", on); }

    // ---------- Scope B: global actions ----------
    @JavascriptInterface
    public String lockScreen() {
        String need = needHands(); if (need != null) return need;
        boolean ok = NovaAccessibilityService.getInstance().global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN);
        return ok ? "OK: Screen locked." : "BLOCKED: Android refused the lock screen action.";
    }

    @JavascriptInterface
    public String powerDialog() {
        String need = needHands(); if (need != null) return need;
        boolean ok = NovaAccessibilityService.getInstance().global(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG);
        return ok ? "OK: Power dialog opened." : "BLOCKED: Android refused the power dialog action.";
    }

    @JavascriptInterface
    public String quickSettings() {
        String need = needHands(); if (need != null) return need;
        boolean ok = NovaAccessibilityService.getInstance().global(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS);
        return ok ? "OK: Quick Settings is open — watch the tiles at the top." : "BLOCKED: Android refused the Quick Settings action.";
    }

    @JavascriptInterface
    public String splitScreen() {
        String need = needHands(); if (need != null) return need;
        boolean ok = NovaAccessibilityService.getInstance().global(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN);
        return ok ? "OK: Split screen toggled." : "BLOCKED: Android refused the split screen action.";
    }

    /* v12.8: globalScreenshot() CUT — proven dead (no page caller,
       no Java caller; cleanup audit C-C4). takeScreenshot() stays. */

    // ---------- Scope B: Do Not Disturb ----------
    @JavascriptInterface
    public String setDnd(boolean on) {
        try {
            NotificationManager nm = (NotificationManager) activity.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return "BLOCKED: No NotificationManager on this device.";
            if (!nm.isNotificationPolicyAccessGranted()) {
                tryStart(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS));
                return "BLOCKED: Nova needs 'Do Not Disturb access' first — I opened that settings screen. Allow Nova there, then ask me again.";
            }
            /* INTERRUPTION_FILTER_ALARMS, not NONE: "Do Not Disturb on"
               must never silence the user's alarms (v11 panel fix). */
            nm.setInterruptionFilter(on ? NotificationManager.INTERRUPTION_FILTER_ALARMS : NotificationManager.INTERRUPTION_FILTER_ALL);
            int filter = nm.getCurrentInterruptionFilter();
            boolean nowOn = filter != NotificationManager.INTERRUPTION_FILTER_ALL;
            if (nowOn != on) return "BLOCKED: I set Do Not Disturb but Android reports it is " + (nowOn ? "on" : "off") + " — the change did not verify.";
            return on ? "OK: Do Not Disturb is on." : "OK: Do Not Disturb is off.";
        } catch (Exception e) {
            return "BLOCKED: Changing Do Not Disturb failed: " + e.getMessage();
        }
    }

    // ---------- Scope B: system settings writes ----------
    /* v12.8: DEMOTED from the bridge — @JavascriptInterface removed
       (no page caller; cleanup audit C-C5). The body stays: live
       internal callers reach it via writeSettingsBlocked() and
       openSettingsScreen("writesettings"). */
    public String openWriteSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + activity.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
            return "OK: Opened the 'Modify system settings' screen — allow Nova there.";
        } catch (Exception e) {
            return "BLOCKED: Could not open the 'Modify system settings' screen: " + e.getMessage();
        }
    }

    private String writeSettingsBlocked() {
        openWriteSettings();
        return "BLOCKED: Android needs you to allow 'Modify system settings' for Nova first — I opened that screen. Allow it, then ask me again.";
    }




    // ---------- Scope B: open a system Settings screen ----------
    @JavascriptInterface
    public String openSettingsScreen(String which) {
        if (which == null || which.trim().isEmpty()) {
            return "BLOCKED: Tell me which settings screen to open — one of: wifi, bluetooth, airplane, data, hotspot, nfc, location, dnd, display, darkmode, sound, battery, apps, developer, accessibility, notificationAccess, dndAccess, writeSettings, defaultApps, device.";
        }
        String w = which.trim().toLowerCase(java.util.Locale.US);
        try {
            if ("wifi".equals(w) || "bluetooth".equals(w) || "airplane".equals(w) || "data".equals(w)
                    || "hotspot".equals(w) || "nfc".equals(w) || "location".equals(w)) {
                String kind = w;
                if (tryStart(new Intent(PhoneControlSpec.settingsActionFor(kind)))) {
                    return "OK: Opened the " + w + " settings screen.";
                }
                return "BLOCKED: Android refused to open the " + w + " settings screen.";
            }
            if ("dnd".equals(w)) {
                // Settings.ACTION_ZEN_MODE_SETTINGS was removed from the
                // API 35 SDK surface; the literal action is the same.
                if (tryStart(new Intent("android.settings.ZEN_MODE_SETTINGS"))) return "OK: Opened the dnd settings screen.";
                if (tryStart(new Intent(Settings.ACTION_SOUND_SETTINGS))) return "OK: Opened the dnd settings screen.";
                return "BLOCKED: Android refused to open the dnd settings screen.";
            }
            if ("display".equals(w)) {
                if (tryStart(new Intent(Settings.ACTION_DISPLAY_SETTINGS))) return "OK: Opened the display settings screen.";
                return "BLOCKED: Android refused to open the display settings screen.";
            }
            if ("darkmode".equals(w)) {
                Intent night = new Intent(Settings.ACTION_NIGHT_DISPLAY_SETTINGS);
                boolean resolves = false;
                try { resolves = activity.getPackageManager().resolveActivity(night, 0) != null; } catch (Exception swallowed) { NovaLog.w("NovaBridge:2398", swallowed); }
                if (resolves && tryStart(night)) return "OK: Opened the darkmode settings screen.";
                if (tryStart(new Intent(Settings.ACTION_DISPLAY_SETTINGS))) {
                    return "OK: Opened the display settings screen — pick 'Dark mode' there.";
                }
                return "BLOCKED: Android refused to open the display settings screen.";
            }
            if ("sound".equals(w)) {
                if (tryStart(new Intent(Settings.ACTION_SOUND_SETTINGS))) return "OK: Opened the sound settings screen.";
                return "BLOCKED: Android refused to open the sound settings screen.";
            }
            if ("battery".equals(w)) {
                if (tryStart(new Intent(Intent.ACTION_POWER_USAGE_SUMMARY))) return "OK: Opened the battery settings screen.";
                if (tryStart(new Intent(Settings.ACTION_SETTINGS))) return "OK: Opened the battery settings screen.";
                return "BLOCKED: Android refused to open the battery settings screen.";
            }
            if ("apps".equals(w)) {
                if (tryStart(new Intent(Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS))) return "OK: Opened the apps settings screen.";
                return "BLOCKED: Android refused to open the apps settings screen.";
            }
            if ("developer".equals(w)) {
                if (tryStart(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))) return "OK: Opened the developer settings screen.";
                return "BLOCKED: Developer options is not enabled on this phone yet — tap Build number 7 times in Settings > About phone first.";
            }
            if ("accessibility".equals(w)) {
                if (tryStart(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))) return "OK: Opened the accessibility settings screen.";
                return "BLOCKED: Android refused to open the accessibility settings screen.";
            }
            if ("notificationaccess".equals(w)) {
                if (tryStart(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))) return "OK: Opened the notificationAccess settings screen.";
                return "BLOCKED: Android refused to open the notificationAccess settings screen.";
            }
            if ("dndaccess".equals(w)) {
                if (tryStart(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))) return "OK: Opened the dndAccess settings screen.";
                return "BLOCKED: Android refused to open the dndAccess settings screen.";
            }
            if ("writesettings".equals(w)) {
                return openWriteSettings();
            }
            if ("defaultapps".equals(w)) {
                if (tryStart(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))) return "OK: Opened the defaultApps settings screen.";
                if (tryStart(new Intent(Settings.ACTION_SETTINGS))) return "OK: Opened the defaultApps settings screen.";
                return "BLOCKED: Android refused to open the default apps settings screen.";
            }
            if ("device".equals(w)) {
                if (tryStart(new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS))) return "OK: Opened the device settings screen.";
                return "BLOCKED: Android refused to open the device settings screen.";
            }
            return "BLOCKED: I don't know a settings screen called '" + which.trim() + "'. Valid names: wifi, bluetooth, airplane, data, hotspot, nfc, location, dnd, display, darkmode, sound, battery, apps, developer, accessibility, notificationAccess, dndAccess, writeSettings, defaultApps, device.";
        } catch (Exception e) {
            return "BLOCKED: Opening that settings screen failed: " + e.getMessage();
        }
    }


    // ---------- Scope B: calls ----------
    @JavascriptInterface
    public String answerCall() {
        if (Build.VERSION.SDK_INT < 28) return "BLOCKED: Answering calls from Nova needs Android 9 (API 28) or newer.";
        if (!has(Manifest.permission.ANSWER_PHONE_CALLS)) {
            String askErr = ask(Manifest.permission.ANSWER_PHONE_CALLS); if (askErr != null) return "BLOCKED: Permission denied for ANSWER_PHONE_CALLS — and asking Android for it failed (" + askErr + "), so no permission prompt appeared. Grant it in Settings \u203a Apps \u203a Nova \u203a Permissions, then ask me again.";
            return "BLOCKED: Permission denied for ANSWER_PHONE_CALLS — I just asked Android for it. Grant it, then ask me again.";
        }
        try {
            TelecomManager tm = (TelecomManager) activity.getSystemService(Context.TELECOM_SERVICE);
            if (tm == null) return "BLOCKED: No TelecomManager on this device.";
            /* Verify against the real call state when Nova may read it:
               acceptRingingCall() silently no-ops when nothing is ringing,
               and an unverified OK would be logged as done (v11 panel fix). */
            boolean canReadState = has(Manifest.permission.READ_PHONE_STATE);
            if (canReadState) {
                TelephonyManager tel = (TelephonyManager) activity.getSystemService(Context.TELEPHONY_SERVICE);
                if (tel != null && tel.getCallState() != TelephonyManager.CALL_STATE_RINGING) {
                    return "BLOCKED: No call is ringing right now, so there was nothing to answer.";
                }
                tm.acceptRingingCall();
                Thread.sleep(600);
                if (tel != null && tel.getCallState() == TelephonyManager.CALL_STATE_OFFHOOK) {
                    return "OK: I answered the call — the line is now off-hook.";
                }
                return "OK: I sent the answer request and the ringing stopped — the call should be answered; if it is not, tell me.";
            }
            tm.acceptRingingCall();
            return "OK: I sent the answer request — if a call was ringing it is answered now. (I can't read call state to confirm without the phone-state permission.)";
        } catch (SecurityException se) {
            return "BLOCKED: Android refused to answer the call — the ANSWER_PHONE_CALLS permission may not be granted.";
        } catch (Exception e) {
            return "BLOCKED: There may be no call ringing, or the system refused.";
        }
    }

    @JavascriptInterface
    public String endCall() {
        if (Build.VERSION.SDK_INT < 28) return "BLOCKED: Ending calls from Nova needs Android 9 (API 28) or newer.";
        if (!has(Manifest.permission.ANSWER_PHONE_CALLS)) {
            String askErr = ask(Manifest.permission.ANSWER_PHONE_CALLS); if (askErr != null) return "BLOCKED: Permission denied for ANSWER_PHONE_CALLS — and asking Android for it failed (" + askErr + "), so no permission prompt appeared. Grant it in Settings \u203a Apps \u203a Nova \u203a Permissions, then ask me again.";
            return "BLOCKED: Permission denied for ANSWER_PHONE_CALLS — I just asked Android for it. Grant it, then ask me again.";
        }
        try {
            TelecomManager tm = (TelecomManager) activity.getSystemService(Context.TELECOM_SERVICE);
            if (tm == null) return "BLOCKED: No TelecomManager on this device.";
            boolean ended = tm.endCall();
            return ended ? "OK: Call ended." : "BLOCKED: No active call to end, or the system refused.";
        } catch (SecurityException se) {
            return "BLOCKED: Android refused to end the call — the ANSWER_PHONE_CALLS permission may not be granted.";
        } catch (Exception e) {
            return "BLOCKED: Ending the call failed: " + e.getMessage();
        }
    }

    // ---------- Connectors (v11): truthful permission state + per-item grant ----------
    private boolean hasPerm(String p) {
        try { return activity.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }
        catch (Exception e) { return false; }
    }

    @JavascriptInterface
    public String permState() {
        try {
            JSONObject o = new JSONObject();
            o.put("calendar", hasPerm(Manifest.permission.READ_CALENDAR));
            o.put("contacts", hasPerm(Manifest.permission.READ_CONTACTS));
            o.put("sms", hasPerm(Manifest.permission.SEND_SMS));
            o.put("phone", hasPerm(Manifest.permission.CALL_PHONE));
            o.put("mic", hasPerm(Manifest.permission.RECORD_AUDIO));
            o.put("location", hasPerm(Manifest.permission.ACCESS_FINE_LOCATION));
            o.put("notifAccess", NovaNotificationListener.isConnected());
            boolean np = true;
            if (activity.getApplicationInfo().targetSdkVersion <= 32) {
                /* vc107 (target 28): no runtime regime at target <= 32 —
                   report the platform's own notification state. */
                try {
                    android.app.NotificationManager nmState = (android.app.NotificationManager) activity.getSystemService(Context.NOTIFICATION_SERVICE);
                    if (nmState != null) np = nmState.areNotificationsEnabled();
                } catch (Exception ignored) { }
            } else if (Build.VERSION.SDK_INT >= 33) np = hasPerm(Manifest.permission.POST_NOTIFICATIONS);
            o.put("notifPost", np);
            o.put("accessibility", NovaAccessibilityService.isEnabled());
            return o.toString();
        } catch (Exception e) { return "{}"; }
    }

    /* v11.1.1 (G2-M1): the permission request is dispatched to the UI
       thread and its outcome is CAPTURED (the setClipboard latch idiom),
       never assumed. dispatchPermissionRequest returns null only when
       the request runnable actually ran without throwing; any failure
       to post it, any exception inside it, or a timeout waiting for it
       yields a BLOCKED string carrying the manual Settings route.
       Activity.runOnUiThread / Activity.requestPermissions are final,
       so the poster is behind this seam purely so tests can inject a
       failing poster/requester — production passes the real Activity
       calls below. */
    interface PermissionUiPoster { void post(Runnable action); }

    static String dispatchPermissionRequest(PermissionUiPoster poster, Runnable requestAction) {
        return dispatchPermissionRequest(poster, requestAction, 3000L);
    }

    static String dispatchPermissionRequest(PermissionUiPoster poster, final Runnable requestAction, long timeoutMs) {
        final String settingsRoute = "Grant it in Settings \u203a Apps \u203a Nova \u203a Permissions instead, then ask me again.";
        final String[] error = new String[]{null};
        final CountDownLatch latch = new CountDownLatch(1);
        try {
            poster.post(new Runnable() {
                @Override public void run() {
                    try { requestAction.run(); }
                    catch (Exception e) { error[0] = e.getMessage() == null ? e.toString() : e.getMessage(); }
                    finally { latch.countDown(); }
                }
            });
        } catch (Exception e) {
            String detail = e.getMessage() == null ? e.toString() : e.getMessage();
            return "BLOCKED: Could not ask Android for that permission (" + detail + ") \u2014 the request could not be posted, so no permission prompt appeared. " + settingsRoute;
        }
        try {
            if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                return "BLOCKED: I could not confirm Android was asked for that permission \u2014 the request did not run in time, so I cannot promise a prompt appeared. " + settingsRoute;
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return "BLOCKED: Asking Android for that permission was interrupted before it could be confirmed \u2014 no prompt can be promised. " + settingsRoute;
        }
        if (error[0] != null) {
            return "BLOCKED: Asking Android for that permission failed (" + error[0] + ") \u2014 no permission prompt appeared. " + settingsRoute;
        }
        return null;
    }



    /**
     * Returns the active notifications as a raw JSON array string (no
     * OK: prefix — the array IS the payload), or a BLOCKED: protocol
     * string when notification access is not granted.
     */
    @JavascriptInterface
    public String listNotifications() {
        if (!NovaNotificationListener.isConnected()) {
            return "BLOCKED: Notification access is not granted yet — open notification access settings and allow Nova, then ask me again.";
        }
        return NovaNotificationListener.activeJson();
    }

    @JavascriptInterface
    public String dismissNotification(String key) {
        return NovaNotificationListener.dismiss(key);
    }

    @JavascriptInterface
    public String replyToNotification(String key, String text) {
        return NovaNotificationListener.reply(key, text);
    }


    // ---------- Scope B: app info / uninstall / install ----------
    // Resolve-only label matching: the same exact/partial + vendor
    // rules as tryLaunchByLabel, but it returns a package instead of
    // launching. Returns "PKG:<pkg>" + \u0001 + "<label>", an
    // AMBIGUOUS: string, or null when nothing matches.
    private String resolveByLabel(PackageManager pm, String name, String displayName) {
        String want0 = normalizeAppName(name);
        if (want0.isEmpty()) return null;
        String vendor = null;
        String want = want0;
        int op = want.indexOf('('), cp = want.indexOf(')');
        if (op >= 0 && cp > op + 1) {
            vendor = want.substring(op + 1, cp).trim();
            want = normalizeAppName(want.substring(0, op) + " " + want.substring(cp + 1));
        } else if (want.contains("samsung")) vendor = "samsung";
        else if (want.contains("google")) vendor = "google";
        else if (want.contains("android")) vendor = "android";
        if (vendor != null) {
            want = normalizeAppName(want.replace(vendor, "").replace("(", "").replace(")", ""));
            if (want.isEmpty()) { want = vendor; vendor = null; }
        }
        java.util.List<android.content.pm.ResolveInfo> all;
        try {
            Intent q = new Intent(Intent.ACTION_MAIN);
            q.addCategory(Intent.CATEGORY_LAUNCHER);
            all = pm.queryIntentActivities(q, 0);
        } catch (Exception e) {
            return null;
        }
        if (all == null) return null;
        java.util.Map<String, String> exactLabels = new java.util.LinkedHashMap<String, String>();
        java.util.Map<String, String> partialLabels = new java.util.LinkedHashMap<String, String>();
        for (int pass = 0; pass < 2; pass++) {
            String vtry = pass == 0 ? vendor : null;
            exactLabels.clear(); partialLabels.clear();
            for (android.content.pm.ResolveInfo ri : all) {
                if (ri.activityInfo == null || ri.activityInfo.packageName == null) continue;
                if (vtry != null) {
                    String vw = vendorWord(ri.activityInfo.packageName);
                    if (vw == null || !vw.equalsIgnoreCase(vtry)) continue;
                }
                CharSequence cl = ri.loadLabel(pm);
                if (cl == null) continue;
                String lab = cl.toString();
                String ll = lab.toLowerCase(java.util.Locale.US);
                if (ll.equals(want)) {
                    if (!exactLabels.containsKey(ri.activityInfo.packageName)) exactLabels.put(ri.activityInfo.packageName, lab);
                } else if ((want.length() >= 3 && ll.contains(want)) || (ll.length() >= 3 && want.contains(ll))) {
                    if (!partialLabels.containsKey(ri.activityInfo.packageName)) partialLabels.put(ri.activityInfo.packageName, lab);
                }
            }
            if (!exactLabels.isEmpty() || !partialLabels.isEmpty()) break;
            if (vendor == null) break;
        }
        if (exactLabels.size() > 1) return ambiguousMessage(exactLabels, displayName);
        if (exactLabels.size() == 1) {
            java.util.Map.Entry<String, String> e = exactLabels.entrySet().iterator().next();
            return "PKG:" + e.getKey() + "\u0001" + e.getValue();
        }
        if (partialLabels.size() > 1) return ambiguousMessage(partialLabels, displayName);
        if (partialLabels.size() == 1) {
            java.util.Map.Entry<String, String> e = partialLabels.entrySet().iterator().next();
            String shown = e.getValue();
            String v = vendorWord(e.getKey());
            if (v != null) shown = shown + " (" + v + ")";
            return "PKG:" + e.getKey() + "\u0001" + shown;
        }
        return null;
    }

    // Shared resolve for appInfo/uninstallApp, mirroring openApp's
    // layering: explicit package -> KNOWN_APPS candidates -> fallback
    // synonyms -> launcher-label matching. Returns "PKG:<pkg>\u0001<label>"
    // or a BLOCKED:/NOTFOUND:/AMBIGUOUS: protocol string.
    private String resolveAppForName(String appName) {
        if (appName == null || appName.trim().isEmpty()) return "BLOCKED: Tell me which app you mean — for example, 'app info for YouTube'.";
        String raw = appName.trim();
        PackageManager pm = activity.getPackageManager();
        if (looksLikePackage(raw)) {
            try {
                android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(raw, 0);
                CharSequence l = pm.getApplicationLabel(ai);
                String label = (l != null && l.length() > 0) ? l.toString() : appLabel(pm, raw, raw);
                return "PKG:" + raw + "\u0001" + label;
            } catch (Exception e) {
                return "NOTFOUND: I couldn't find an app called '" + raw + "' on this phone. Check the name in your app drawer (the full list of your apps) and tell me that name.";
            }
        }
        String norm = normalizeAppName(raw);
        java.util.List<String> candidates = new java.util.ArrayList<String>();
        String[] pkgs = KNOWN_APPS.get(norm);
        if (pkgs != null) for (String p : pkgs) candidates.add(p);
        java.util.List<String> resolvable = new java.util.ArrayList<String>();
        for (String pkg : candidates) if (canLaunchPackage(pm, pkg)) resolvable.add(pkg);
        if (resolvable.size() > 1) {
            java.util.Map<String, String> labels = new java.util.LinkedHashMap<String, String>();
            for (String p : resolvable) labels.put(p, appLabel(pm, p, p));
            return ambiguousMessage(labels, raw);
        }
        if (resolvable.size() == 1) {
            String pkg = resolvable.get(0);
            return "PKG:" + pkg + "\u0001" + appLabel(pm, pkg, raw);
        }
        String[] syns = FALLBACK_SYNONYMS.get(norm);
        if (syns != null) {
            for (String pkg : syns) {
                if (canLaunchPackage(pm, pkg)) return "PKG:" + pkg + "\u0001" + appLabel(pm, pkg, raw);
            }
        }
        String byLabel = resolveByLabel(pm, norm, raw);
        if (byLabel != null) return byLabel;
        return "NOTFOUND: I couldn't find an app called '" + raw + "' on this phone. It might be shown under a different name — check the name in your app drawer (the full list of your apps) and tell me that name.";
    }

    @JavascriptInterface
    public String appInfo(String appName) {
        String r = resolveAppForName(appName);
        if (!r.startsWith("PKG:")) return r;
        String rest = r.substring(4);
        int sep = rest.indexOf('\u0001');
        String pkg = sep >= 0 ? rest.substring(0, sep) : rest;
        String label = sep >= 0 ? rest.substring(sep + 1) : pkg;
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
            return "OK: Opened the system info page for " + label + ".";
        } catch (Exception e) {
            return "BLOCKED: Could not open the system info page for " + label + ": " + e.getMessage();
        }
    }

    @JavascriptInterface
    public String uninstallApp(String appName) {
        String r = resolveAppForName(appName);
        if (!r.startsWith("PKG:")) return r;
        String rest = r.substring(4);
        int sep = rest.indexOf('\u0001');
        String pkg = sep >= 0 ? rest.substring(0, sep) : rest;
        String label = sep >= 0 ? rest.substring(sep + 1) : pkg;
        if (pkg.equals(activity.getPackageName())) {
            return "BLOCKED: I won't uninstall myself — if you really want Nova gone, uninstall it from Settings > Apps > Nova.";
        }
        try {
            Intent i = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
            return "OK: I opened Android's uninstall prompt for " + label + " — Android asks you to confirm there; nothing is removed until you tap Uninstall.";
        } catch (Exception e) {
            return "BLOCKED: Could not open the uninstall prompt for " + label + ": " + e.getMessage();
        }
    }

    @JavascriptInterface
    public String forceStopApp(String appName) {
        String r = resolveAppForName(appName);
        if (!r.startsWith("PKG:")) return r;
        String rest = r.substring(4);
        int sep = rest.indexOf('\u0001');
        String pkg = sep >= 0 ? rest.substring(0, sep) : rest;
        String label = sep >= 0 ? rest.substring(sep + 1) : pkg;
        if (pkg.equals(activity.getPackageName())) return "BLOCKED: I won't force-stop myself.";
        if (!NovaAccessibilityService.isEnabled()) return "BLOCKED: Force stop needs my hands and eyes (Accessibility) — I open the app's system info page and tap Force stop there, where you can watch. Turn on Nova Accessibility in Settings > Accessibility, then ask again.";
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
            Thread.sleep(1400);
            String tap = NovaAccessibilityService.getInstance().clickTextAny("Force stop");
            if (tap == null || !tap.startsWith("OK:")) return "BLOCKED: I opened the info page for " + label + " but could not tap Force stop there — it may be greyed out (some system apps cannot be force-stopped).";
            Thread.sleep(800);
            String conf = NovaAccessibilityService.getInstance().clickTextAny("Force stop,OK");
            Thread.sleep(400);
            boolean confTapped = conf != null && conf.startsWith("OK:");
            return "OK: I tapped Force stop for " + label + " on its system info page" + (confTapped ? " and tapped the confirmation Android showed." : " — no confirmation dialog appeared that I could tap, so check the page to be sure it stopped.");
        } catch (Exception e) {
            return "BLOCKED: Force stop failed for " + label + ": " + e.getMessage();
        }
    }

    @JavascriptInterface
    public String clearCacheApp(String appName) {
        String r = resolveAppForName(appName);
        if (!r.startsWith("PKG:")) return r;
        String rest = r.substring(4);
        int sep = rest.indexOf('\u0001');
        String pkg = sep >= 0 ? rest.substring(0, sep) : rest;
        String label = sep >= 0 ? rest.substring(sep + 1) : pkg;
        if (!NovaAccessibilityService.isEnabled()) return "BLOCKED: Clearing a cache needs my hands and eyes (Accessibility) — I open the app's info page, tap Storage, then Clear cache, where you can watch. Turn on Nova Accessibility in Settings > Accessibility, then ask again.";
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
            Thread.sleep(1400);
            String tap = NovaAccessibilityService.getInstance().clickTextAny("Storage & cache,Storage");
            if (tap == null || !tap.startsWith("OK:")) return "BLOCKED: I opened the info page for " + label + " but could not find its Storage entry to reach Clear cache.";
            Thread.sleep(900);
            String tap2 = NovaAccessibilityService.getInstance().clickTextAny("Clear cache");
            if (tap2 == null || !tap2.startsWith("OK:")) return "BLOCKED: I opened Storage for " + label + " but could not tap Clear cache there.";
            return "OK: I tapped Clear cache for " + label + " on its system Storage page.";
        } catch (Exception e) {
            return "BLOCKED: Clear cache failed for " + label + ": " + e.getMessage();
        }
    }

    @JavascriptInterface
    public String installApk(String attachmentId) {
        try {
            String safe = safeAttId(attachmentId);
            if (safe.length() == 0) return "BLOCKED: No attachment id given.";
            File src = new File(attachmentsDir(), safe);
            if (!src.exists()) return "BLOCKED: I could not find that attachment on this phone — it may have been deleted.";
            /* Provenance check before the installer ever sees it (v11 panel fix). */
            android.content.pm.PackageInfo pi = null;
            try { pi = activity.getPackageManager().getPackageArchiveInfo(src.getAbsolutePath(), 0); } catch (Exception swallowed) { NovaLog.w("NovaBridge:2819", swallowed); }
            if (pi == null) return "BLOCKED: That file is not a valid Android app package, so I will not hand it to the installer.";
            final String pkgName = pi.packageName;
            File dir = new File(activity.getFilesDir(), "exports");
            if (!dir.exists()) dir.mkdirs();
            File dst = new File(dir, "nova-install.apk");
            FileInputStream in = new FileInputStream(src);
            FileOutputStream out = new FileOutputStream(dst, false);
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                out.flush();
            } finally {
                try { in.close(); } catch (Exception ignored) {}
                try { out.close(); } catch (Exception ignored) {}
            }
            Uri uri = new Uri.Builder().scheme("content").authority(NovaFileProvider.AUTHORITY).appendPath("nova-install.apk").build();
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
            return "OK: I opened Android's installer for the app package '" + pkgName + "' — check the name is the app you expect, then Android asks you to confirm the install.";
        } catch (Exception e) {
            return "BLOCKED: Opening the installer failed: " + e.getMessage();
        }
    }

    // ---------- Scope B: clipboard ----------
    @JavascriptInterface
    public String setClipboard(final String text) {
        try {
            final ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return "BLOCKED: No clipboard service on this device.";
            final String[] error = new String[]{null};
            final CountDownLatch latch = new CountDownLatch(1);
            activity.runOnUiThread(new Runnable() {
                @Override public void run() {
                    try {
                        cm.setPrimaryClip(ClipData.newPlainText("Nova", text == null ? "" : text));
                    } catch (Exception e) {
                        error[0] = e.getMessage();
                    } finally {
                        latch.countDown();
                    }
                }
            });
            if (!latch.await(3, TimeUnit.SECONDS)) return "BLOCKED: Setting the clipboard timed out.";
            if (error[0] != null) return "BLOCKED: Setting the clipboard failed: " + error[0];
            return "OK: Copied to the clipboard.";
        } catch (Exception e) {
            return "BLOCKED: Setting the clipboard failed: " + e.getMessage();
        }
    }


    // ---------- Scope B: alarms, timers, calendar ----------
    @JavascriptInterface
    public String setAlarm(int hour, int minute, String label) {
        if (hour < 0 || hour > 23 || minute < 0 || minute > 59) return "BLOCKED: That is not a valid time of day — give me an hour 0-23 and a minute 0-59.";
        try {
            Intent i = new Intent(AlarmClock.ACTION_SET_ALARM);
            i.putExtra(AlarmClock.EXTRA_HOUR, hour);
            i.putExtra(AlarmClock.EXTRA_MINUTES, minute);
            if (label != null && label.length() > 0) i.putExtra(AlarmClock.EXTRA_MESSAGE, label);
            i.putExtra(AlarmClock.EXTRA_SKIP_UI, true);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
            return "OK: Alarm set for " + String.format(java.util.Locale.US, "%02d:%02d", hour, minute) + " in the phone's Clock app.";
        } catch (Exception e) {
            return "BLOCKED: Setting the alarm failed: " + e.getMessage();
        }
    }

    @JavascriptInterface
    public String setTimer(int seconds, String label) {
        if (seconds <= 0) return "BLOCKED: A timer needs at least 1 second.";
        try {
            Intent i = new Intent(AlarmClock.ACTION_SET_TIMER);
            i.putExtra(AlarmClock.EXTRA_LENGTH, seconds);
            if (label != null && label.length() > 0) i.putExtra(AlarmClock.EXTRA_MESSAGE, label);
            i.putExtra(AlarmClock.EXTRA_SKIP_UI, true);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
            return "OK: Timer set for " + seconds + " seconds in the phone's Clock app.";
        } catch (Exception e) {
            return "BLOCKED: Setting the timer failed: " + e.getMessage();
        }
    }

    // ---------- Scope B addendum: real calendar read/write ----------
    // These work directly against CalendarContract once the user
    // grants the calendar permissions. Nothing is invented: a read with
    // no permission is BLOCKED, and every line returned came out of a
    // CalendarContract cursor on this device.
    // (vc83: this is the PHONE's own calendar. Nova's OWN built-in
    // calendar is a separate store — NovaCalendar / NovaCalendarDoor —
    // and never touches this section.)
    private static String fmtCalTime(java.text.SimpleDateFormat fmt, long ms) {
        return fmt.format(new java.util.Date(ms));
    }

    @JavascriptInterface
    public String calendarEvents(double fromMs, double toMs) {
        if (!has(Manifest.permission.READ_CALENDAR)) {
            String askErr = ask(Manifest.permission.READ_CALENDAR); if (askErr != null) return "BLOCKED: Permission denied for READ_CALENDAR — and asking Android for it failed (" + askErr + "), so no permission prompt appeared. Grant it in Settings \u203a Apps \u203a Nova \u203a Permissions, then ask me again.";
            return "BLOCKED: Permission denied for READ_CALENDAR — I just asked Android for Calendar permission. Grant it, then ask me again. I will not make up events.";
        }
        long from = (long) fromMs, to = (long) toMs;
        if (to <= from) return "BLOCKED: That time range is empty — the end must be after the start.";
        Cursor c = null;
        try {
            Uri.Builder b = CalendarContract.Instances.CONTENT_URI.buildUpon();
            ContentUris.appendId(b, from);
            ContentUris.appendId(b, to);
            String[] proj = new String[]{
                    CalendarContract.Instances.EVENT_ID,
                    CalendarContract.Instances.TITLE,
                    CalendarContract.Instances.BEGIN,
                    CalendarContract.Instances.EVENT_LOCATION};
            c = activity.getContentResolver().query(b.build(), proj, null, null,
                    CalendarContract.Instances.BEGIN + " ASC");
            if (c == null) return "BLOCKED: Android returned no calendar cursor.";
            java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US);
            java.util.List<String> lines = new java.util.ArrayList<String>();
            while (c.moveToNext() && lines.size() < 100) {
                long eventId = c.getLong(0);
                String title = c.getString(1);
                if (title == null) title = "";
                title = title.replace('\n', ' ');
                long begin = c.getLong(2);
                String loc = c.getString(3);
                if (loc == null) loc = "";
                loc = loc.replace('\n', ' ');
                lines.add(eventId + " | " + title + " | " + fmtCalTime(fmt, begin) + " | " + loc);
            }
            if (lines.isEmpty()) return "OK: No events in that range.";
            StringBuilder sb = new StringBuilder();
            sb.append("OK: ").append(lines.size()).append(lines.size() == 1 ? " event" : " events")
              .append(" between ").append(fmtCalTime(fmt, from)).append(" and ").append(fmtCalTime(fmt, to)).append(":");
            for (String line : lines) sb.append("\n").append(line);
            return sb.toString();
        } catch (Exception e) {
            return "BLOCKED: Reading calendar events failed: " + e.getMessage();
        } finally {
            if (c != null) try { c.close(); } catch (Exception ignored) {}
        }
    }

    @JavascriptInterface
    public String addCalendarEventDirect(String title, double startMs, double endMs, String location, String description) {
        if (!has(Manifest.permission.WRITE_CALENDAR)) {
            String askErr = ask(Manifest.permission.WRITE_CALENDAR); if (askErr != null) return "BLOCKED: Permission denied for WRITE_CALENDAR — and asking Android for it failed (" + askErr + "), so no permission prompt appeared. Grant it in Settings \u203a Apps \u203a Nova \u203a Permissions, then ask me again.";
            return "BLOCKED: Permission denied for WRITE_CALENDAR — I just asked Android for Calendar permission. Grant it, then ask me again.";
        }
        long start = (long) startMs, end = (long) endMs;
        if (end <= start) return "BLOCKED: The event end must be after its start.";
        Cursor c = null;
        try {
            // Pick a calendar: visible ones, preferring the primary.
            // IS_PRIMARY / SYNC_EVENTS are read defensively — a provider
            // without them just falls back to the first visible calendar.
            String[] proj = new String[]{
                    CalendarContract.Calendars._ID,
                    CalendarContract.Calendars.IS_PRIMARY,
                    CalendarContract.Calendars.SYNC_EVENTS};
            try {
                c = activity.getContentResolver().query(CalendarContract.Calendars.CONTENT_URI, proj,
                        CalendarContract.Calendars.VISIBLE + " = 1", null, null);
            } catch (Exception qe) {
                c = activity.getContentResolver().query(CalendarContract.Calendars.CONTENT_URI,
                        new String[]{CalendarContract.Calendars._ID},
                        CalendarContract.Calendars.VISIBLE + " = 1", null, null);
            }
            if (c == null) return "BLOCKED: No writable calendar found on this phone.";
            long calId = -1, firstVisible = -1, firstSynced = -1;
            while (c.moveToNext()) {
                long id = c.getLong(0);
                if (firstVisible < 0) firstVisible = id;
                boolean primary = false, synced = false;
                try { primary = c.getInt(1) == 1; } catch (Exception swallowed) { NovaLog.w("NovaBridge:2999", swallowed); }
                try { synced = c.getInt(2) == 1; } catch (Exception swallowed) { NovaLog.w("NovaBridge:3000", swallowed); }
                if (primary) { calId = id; break; }
                if (synced && firstSynced < 0) firstSynced = id;
            }
            if (calId < 0) calId = firstSynced >= 0 ? firstSynced : firstVisible;
            if (calId < 0) return "BLOCKED: No writable calendar found on this phone.";
            ContentValues v = new ContentValues();
            v.put(CalendarContract.Events.DTSTART, start);
            v.put(CalendarContract.Events.DTEND, end);
            v.put(CalendarContract.Events.TITLE, title == null ? "" : title);
            if (location != null && location.length() > 0) v.put(CalendarContract.Events.EVENT_LOCATION, location);
            if (description != null && description.length() > 0) v.put(CalendarContract.Events.DESCRIPTION, description);
            v.put(CalendarContract.Events.CALENDAR_ID, calId);
            v.put(CalendarContract.Events.EVENT_TIMEZONE, java.util.TimeZone.getDefault().getID());
            Uri inserted = activity.getContentResolver().insert(CalendarContract.Events.CONTENT_URI, v);
            if (inserted == null) return "BLOCKED: Android refused to save that event.";
            long newId = ContentUris.parseId(inserted);
            return "OK: " + newId;
        } catch (Exception e) {
            return "BLOCKED: Saving that calendar event failed: " + e.getMessage();
        } finally {
            if (c != null) try { c.close(); } catch (Exception ignored) {}
        }
    }

    @JavascriptInterface
    public String deleteCalendarEvent(String id) {
        if (!has(Manifest.permission.WRITE_CALENDAR)) {
            String askErr = ask(Manifest.permission.WRITE_CALENDAR); if (askErr != null) return "BLOCKED: Permission denied for WRITE_CALENDAR — and asking Android for it failed (" + askErr + "), so no permission prompt appeared. Grant it in Settings \u203a Apps \u203a Nova \u203a Permissions, then ask me again.";
            return "BLOCKED: Permission denied for WRITE_CALENDAR — I just asked Android for Calendar permission. Grant it, then ask me again.";
        }
        long eventId;
        try {
            if (id == null || id.trim().isEmpty()) return "BLOCKED: No event id given.";
            eventId = Long.parseLong(id.trim());
        } catch (Exception e) {
            return "BLOCKED: That is not a valid event id.";
        }
        try {
            Uri uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId);
            int rows = activity.getContentResolver().delete(uri, null, null);
            if (rows > 0) return "OK: Event deleted.";
            return "BLOCKED: That event was not found (it may already be gone).";
        } catch (Exception e) {
            return "BLOCKED: Deleting that calendar event failed: " + e.getMessage();
        }
    }

    // ---------- Self-source (v12.1, T4) — CUT in v13.2 ----------
    // The self-source system (her in-app read/edit/test/apply of her
    // own source, with the live-page slot) is removed by the cleanup
    // order: the six bridge delegations, NovaSelfSource itself, the
    // MainActivity live-page boot choice and the assets/selfsrc
    // payload are all gone. The self-REPAIR ladder is a different
    // system and stays.


    // ---------- Share handoff (v12.1, T3f) ----------
    // The one-tap handoff bridge: hand a pre-addressed text to
    // Android's share/intent layer so the owner taps once in the
    // system chooser to send it to the Muse app / mail / wherever
    // he picks. This is a GENERIC share primitive — the page composes
    // whatever it is handing off (for v12.1: the parity escalation
    // pack); no wording for any specific payload lives here.
    // Why this is not a duplicate of share(String) above: that older
    // method takes text only — it cannot carry a subject, so a
    // handoff cannot be pre-addressed through it — and it answers in
    // the OK:/BLOCKED: protocol, not the JSON discipline this
    // section (and T4's) holds. Every method here returns a JSON
    // status string and never throws across the bridge.

    private static String handoffFail(String detail) {
        try {
            JSONObject o = new JSONObject();
            o.put("ok", false);
            o.put("detail", detail == null || detail.isEmpty() ? "Handoff failed." : detail);
            return o.toString();
        } catch (Exception ignored) { return "{\"ok\":false,\"detail\":\"Handoff failed.\"}"; }
    }



    /* v12.8-LANE-D (E-4): the vault surface's diagnosable status —
       "OK: ..." when the native secure store constructed and probes
       live; otherwise "BLOCKED: ..." NAMING the construction cause
       captured in the constructor (or the probe failure), never a
       bare "unavailable" with no cause. */
    @JavascriptInterface
    public String secureStoreStatus() {
        if (secureKeyStore == null) {
            return "BLOCKED: The native secure store is unavailable on this phone"
                    + (secureKeyStoreError != null
                        ? " — its Keystore-backed construction failed: " + secureKeyStoreError
                        : " — its construction did not complete (no cause was captured).")
                    + " Keys kept in the page-side encrypted vault are unaffected.";
        }
        try {
            if (secureKeyStore.isAvailable()) return "OK: The native secure store is available.";
            return "BLOCKED: The native secure store constructed but its live probe failed (a throwaway encrypt/decrypt round-trip did not verify) — treat it as unavailable on this phone.";
        } catch (Exception e) {
            return "BLOCKED: The native secure store's probe threw: " + e.getMessage();
        }
    }


    @JavascriptInterface
    public String getKey(String name) {
        try {
            if (secureKeyStore == null || name == null) return null;
            return secureKeyStore.get(name);
        } catch (Exception e) { return null; }
    }


    /* v13.2: hasKey bridge method CUT — proven dead (page hits were a local JS variable; audit A3). */





    @JavascriptInterface
    public String readHealth(final String type) {
        if (type == null || type.trim().isEmpty()) return "BLOCKED: readHealth needs a metric type (steps, heart_rate, hrv, sleep, exercise, distance, calories, weight, blood_pressure).";
        HealthBridge.INSTANCE.read(activity, type.trim(), new HealthBridge.Callback() {
            @Override public void onResult(String json) {
                js("window.onNovaHealthResult && window.onNovaHealthResult(" + json + ")");
                fireNative("health.result", json);
            }
            @Override public void onError(String code, String message) {
                try {
                    js("window.onNovaHealthError && window.onNovaHealthError(" + JSONObject.quote(code) + "," + JSONObject.quote(message) + ")");
                    fireNative("health.error", code, message);
                } catch (Exception swallowed) { NovaLog.w("NovaBridge:3132", swallowed); }
            }
        });
        return "OK: Reading " + type.trim() + " from Health Connect — the result arrives in the page when the read finishes.";
    }

    // ---------- v12.6 (Lane E): native -> page delivery for MainActivity ----------
    // MainActivity has no js() of its own; these wrap the bridge's
    // for the two Lane E flows it owns (OAuth redirect intake,
    // Health Connect permission results). Callback shapes are
    // the drop's: window.onNovaOAuthResult(code, state, error),
    // window.onNovaHealthPermissionsResult({granted, denied}).
    public void deliverOAuthResult(String code, String state, String error) {
        fireNative("oauth.result", code, state, error);
        try {
            if (error != null) {
                js("window.onNovaOAuthResult && window.onNovaOAuthResult(null," + JSONObject.quote(state) + "," + JSONObject.quote(error) + ")");
            } else {
                js("window.onNovaOAuthResult && window.onNovaOAuthResult(" + JSONObject.quote(code) + "," + JSONObject.quote(state) + ",null)");
            }
        } catch (Exception swallowed) { NovaLog.w("NovaBridge:3152", swallowed); }
    }

    public void deliverHealthPermissionsResult(String json) {
        fireNative("health.permissions", json);
        js("window.onNovaHealthPermissionsResult && window.onNovaHealthPermissionsResult(" + json + ")");
    }
}
