package com.nova.agent;

import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Nova v12 — the any-phone device profile (user order 2026-11-12
 * 05:33 EST, "ANY PHONE": Nova is not built for one handset — on any
 * phone she lands on, she first builds a device profile and registers
 * herself to it). This class is the DATA COLLECTION half: pure reads
 * of what the device reports about itself, assembled as one JSON
 * object. No user configuration, no writes, no decisions — what the
 * profile MEANS (survival strategy, tool/model tiers, hardware-gated
 * features, the capability registry seed) is decided by the layers
 * that consume this JSON, never here.
 *
 * Shape (keys are stable; consumers may rely on their presence):
 *   manufacturer, model, device        — Build identity strings
 *   sdkInt                             — Build.VERSION.SDK_INT (API level)
 *   socModel, socManufacturer          — Build.SOC_MODEL /
 *       SOC_MANUFACTURER on API 31+; below 31 the SoC fields did not
 *       exist, so socModel falls back to Build.HARDWARE and
 *       socManufacturer to "" (graceful, never a throw)
 *   supportedAbis                      — Build.SUPPORTED_ABIS, in
 *       the device's own preference order
 *   totalRamBytes                      — ActivityManager.MemoryInfo
 *   totalStorageBytes, freeStorageBytes — StatFs on the internal
 *       data volume
 *   screenDensityDpi                   — display metrics density
 *   survivalClass, survivalStrategy    — v12 (Track E-Native): the
 *       any-phone survival lookup over the curated asset
 *       assets/device-survival.json (maker → background-killing class
 *       + per-maker survival strategy). A maker the asset does not
 *       list — or an unreadable asset — yields survivalClass
 *       "unknown" and an empty strategy: never a guess presented as
 *       fact.
 *   avf                                — v12.1 (STEERING-11 R3):
 *       PROBE-ONLY AVF fields {featureFlag, permissions,
 *       capabilityNonProtectedVm}; see avfJson(). Never wired to
 *       any VM claim.
 *   location                           — vc66 (F10): the held
 *       location state from NovaLocation (state always; fix
 *       fields only when a fix is actually held — never a
 *       guessed place).
 *
 * Every field is collected behind its own guard: a device (or a
 * shadow, in tests) that cannot answer one question still gets a
 * profile with that field at its empty/zero value. profileJson()
 * itself never throws.
 */
public final class NovaDeviceProfile {
    private NovaDeviceProfile() { }

    /** SoC model: the real SoC field on API 31+, Build.HARDWARE
     *  below it. The SDK_INT guard runs BEFORE the field is touched,
     *  so an older runtime never links against a missing field. */
    static String socModel() {
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                String s = Build.SOC_MODEL;
                if (s != null && !s.trim().isEmpty()) return s;
            }
        } catch (Exception ignored) { }
        try { return Build.HARDWARE == null ? "" : Build.HARDWARE; }
        catch (Exception ignored) { return ""; }
    }

    /** SoC manufacturer: API 31+ only; "" below it (no honest
     *  pre-31 source exists — never guessed from the brand). */
    static String socManufacturer() {
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                String s = Build.SOC_MANUFACTURER;
                return s == null ? "" : s;
            }
        } catch (Exception ignored) { }
        return "";
    }

    private static String str(String s) { return s == null ? "" : s; }

    /** Asset carrying the curated maker survival data. */
    static final String SURVIVAL_ASSET = "device-survival.json";

    /** Load + parse the survival asset; null on any failure (the
     *  lookup then honestly reports "unknown"). Never throws. */
    static JSONObject loadSurvivalData(Context context) {
        try {
            java.io.InputStream in = context.getAssets().open(SURVIVAL_ASSET);
            try {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                return new JSONObject(new String(out.toByteArray(), "UTF-8"));
            } finally { in.close(); }
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Pure lookup over the parsed survival asset: the maker entry for
     * a manufacturer string, matched case-insensitively against each
     * entry's key and its aliases (Build.MANUFACTURER values vary in
     * case — "samsung", "Xiaomi", "vivo" — and sub-brands like Redmi
     * report under their parent). Returns null when nothing matches.
     * Kept static + data-in so the Robolectric suite can drive it
     * with the real asset content.
     */
    static JSONObject survivalEntry(String manufacturer, JSONObject data) {
        if (manufacturer == null || data == null) return null;
        String want = manufacturer.trim().toLowerCase(java.util.Locale.US);
        if (want.isEmpty()) return null;
        try {
            JSONObject makers = data.optJSONObject("makers");
            if (makers == null) return null;
            java.util.Iterator<String> keys = makers.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONObject entry = makers.optJSONObject(key);
                if (entry == null) continue;
                if (key.toLowerCase(java.util.Locale.US).equals(want)) return entry;
                JSONArray aliases = entry.optJSONArray("aliases");
                if (aliases != null) {
                    for (int i = 0; i < aliases.length(); i++) {
                        if (want.equals(aliases.optString(i, "").trim().toLowerCase(java.util.Locale.US))) return entry;
                    }
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    /** {survivalClass, survivalStrategy} for a manufacturer; the
     *  class is "unknown" (strategy "") for any unlisted maker. */
    static String[] survivalFor(String manufacturer, JSONObject data) {
        JSONObject entry = survivalEntry(manufacturer, data);
        if (entry == null) return new String[] { "unknown", "" };
        String cls = entry.optString("survivalClass", "").trim();
        if (cls.isEmpty()) return new String[] { "unknown", "" };
        /* Asset schema per maker entry: survivalClass + strategy
           (+ displayName + aliases). The PROFILE keys these map to
           are survivalClass / survivalStrategy. */
        return new String[] { cls, entry.optString("strategy", "") };
    }

    /* ---------- AVF probe fields (v12.1, STEERING-11 R3) ----------
     * PROBE-ONLY: these fields report what this body advertises for
     * the Android Virtualization Framework; they are never wired to
     * any VM claim or feature. No device constants are hard-coded —
     * on a future capable body (Tensor / Exynos 2500+ / Dimensity
     * 9400+) the same probes light up from the same code.
     *
     *   featureFlag               — PackageManager.hasSystemFeature(
     *       "android.software.virtualization_framework")
     *   permissions               — checkSelfPermission state for
     *       MANAGE_VIRTUAL_MACHINE + USE_CUSTOM_VIRTUAL_MACHINE,
     *       each "granted" | "not-granted". Both are
     *       signature|privileged|development permissions, so a
     *       normal app reads "not-granted" — which is the truth,
     *       reported as-is.
     *   capabilityNonProtectedVm  — "absent" when the feature flag
     *       is absent (the S23 FE truth: the capability bit does
     *       not exist in its firmware). When the flag IS present,
     *       the capability bits live behind @SystemApi
     *       (VirtualizationService / VirtualMachineManager
     *       getCapabilities) — verified against the android-35
     *       public SDK: the public VirtualDeviceManager surface
     *       covers companion virtual displays only and exposes no
     *       AVF capability API, so the honest value is
     *       "not-probeable-from-app (SystemApi)".
     */
    static final String AVF_FEATURE = "android.software.virtualization_framework";
    static final String PERM_MANAGE_VM = "android.permission.MANAGE_VIRTUAL_MACHINE";
    static final String PERM_CUSTOM_VM = "android.permission.USE_CUSTOM_VIRTUAL_MACHINE";

    private static String permState(Context context, String perm) {
        try {
            return context.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
                    ? "granted" : "not-granted";
        } catch (Exception ignored) { return "not-granted"; }
    }

    static JSONObject avfJson(Context context) {
        JSONObject avf = new JSONObject();
        boolean feature = false;
        try {
            PackageManager pm = context.getPackageManager();
            feature = pm != null && pm.hasSystemFeature(AVF_FEATURE);
        } catch (Exception ignored) { feature = false; }
        try { avf.put("featureFlag", feature); } catch (Exception ignored) { }
        try {
            JSONObject perms = new JSONObject();
            perms.put("MANAGE_VIRTUAL_MACHINE", permState(context, PERM_MANAGE_VM));
            perms.put("USE_CUSTOM_VIRTUAL_MACHINE", permState(context, PERM_CUSTOM_VM));
            avf.put("permissions", perms);
        } catch (Exception ignored) { }
        try {
            avf.put("capabilityNonProtectedVm",
                    feature ? "not-probeable-from-app (SystemApi)" : "absent");
        } catch (Exception ignored) { }
        return avf;
    }

    public static String profileJson(Context context) {
        JSONObject o = new JSONObject();
        try { o.put("manufacturer", str(Build.MANUFACTURER)); } catch (Exception ignored) { }
        try { o.put("model", str(Build.MODEL)); } catch (Exception ignored) { }
        try { o.put("device", str(Build.DEVICE)); } catch (Exception ignored) { }
        try { o.put("sdkInt", Build.VERSION.SDK_INT); } catch (Exception ignored) { }
        try { o.put("socModel", socModel()); } catch (Exception ignored) { }
        try { o.put("socManufacturer", socManufacturer()); } catch (Exception ignored) { }
        try {
            JSONArray abis = new JSONArray();
            if (Build.SUPPORTED_ABIS != null) {
                for (String abi : Build.SUPPORTED_ABIS) abis.put(str(abi));
            }
            o.put("supportedAbis", abis);
        } catch (Exception ignored) { }
        try {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            o.put("totalRamBytes", mi.totalMem);
            o.put("freeRamBytes", mi.availMem);
        } catch (Exception ignored) { }
        try {
            StatFs fs = new StatFs(Environment.getDataDirectory().getPath());
            o.put("totalStorageBytes", fs.getTotalBytes());
            o.put("freeStorageBytes", fs.getAvailableBytes());
        } catch (Exception ignored) { }
        try {
            o.put("screenDensityDpi", context.getResources().getDisplayMetrics().densityDpi);
        } catch (Exception ignored) { }
        try {
            String[] s = survivalFor(str(Build.MANUFACTURER), loadSurvivalData(context));
            o.put("survivalClass", s[0]);
            o.put("survivalStrategy", s[1]);
        } catch (Exception ignored) {
            try { o.put("survivalClass", "unknown"); o.put("survivalStrategy", ""); } catch (Exception ignored2) { }
        }
        try { o.put("avf", avfJson(context)); } catch (Exception ignored) { }
        /* vc66 (F10): the held location state joins the device
           read — {state} always, the fix fields only when a fix
           is actually held (NovaLocation.profileJson carries the
           honesty discipline: NO_FIX / NO_PERMISSION serialise
           state alone, never a guessed place). Last-known only:
           this read never blocks and never asks permission. */
        try { o.put("location", NovaLocation.INSTANCE.profileJson(context)); } catch (Exception ignored) { }
        return o.toString();
    }
}
