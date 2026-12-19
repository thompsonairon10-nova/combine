# APK Build Guide — Nova-Powers-CLI reference for combine

**Source repo:** `/Users/aironthompson/combine` (linked as `projects/combine`)
**Phone project:** `apps/phone-android/`
**Package:** `com.nova.agent`
**Version (vc324):** 15.5.232, versionCode 324
**APK output:** `dist/<APP_NAME>.apk` (signed, per-app key)

---

## 1. Build script

The canonical pipeline is at:
`/Users/aironthompson/combine/apps/phone-android/assets/apk-build.sh`

It is a **no-Gradle, no-network** APK packaging pipeline with 9 steps:

| Step | Role | Tool |
|------|------|------|
| 0 | stage (read marker + manifest, select platform jar, enforce shape/namespace gates) | shell |
| 1 | compile resources | `aapt2 compile` |
| 2 | link resources + manifest into unsigned.apk | `aapt2 link` |
| 3 | Kotlin compile (only if `.kt` sources present) | `kotlinc` |
| 4 | Java compile | `javac` |
| 5 | dex (D8/R8) | `d8` via `com.android.tools.r8.D8` |
| 6 | assemble (add classes*.dex into APK) | `jar uf` |
| 7 | zipalign | `zipalign -f -P 16 4` |
| 8 | sign | `apksigner sign` (or skip for `unsigned`/`test` modes) |
| 9 | verify (apksigner verify, zipalign -c, aapt2 badging vs manifest) | `apksigner`, `zipalign`, `aapt2` |

Success ends with `DONE exit=0` only after step 9 passes and badging matches the manifest read at step 0.

---

## 2. Toolchain layout

Expected at `$APK_TOOLS_HOME` (default `$PREFIX/opt/android`, resolved through `$APK_TOOLS_BIN`):

```
$APK_TOOLS_HOME/
  bin/
    aapt2      (must be executable)
    aapt
    zipalign   (must be executable)
    adb        (ARM64 native pin, build-tools 37.0.0)
    fastboot
  lib/
    d8.jar
    apksigner.jar
    core-lambda-stubs.jar
  platforms/
    android-34/android.jar   (default)
    android-35/android.jar
  kotlin/
    lib/kotlin-compiler.jar   (JetBrains Kotlin 2.2.21)
    lib/kotlin-stdlib.jar
```

Java tools (`java`, `javac`, `jar`, `keytool`) come from `$JAVA_HOME/bin` or PATH.

Environment variables:
- `APK_TOOLS_HOME` — Android tools root (default `$PREFIX/opt/android`)
- `APK_TOOLS_BIN` — overrides `$APK_TOOLS_HOME/bin`
- `JAVA_HOME` — JDK root
- `APK_SIGNING_DIR` — signing key directory (default `$HOME/.nova-android/signing`)
- `APK_ROAD` — `scaffold` (default) or `full`
- `APK_OUT_MODE` — `perapp` (default), `unsigned`, or `test`

---

## 3. Signing keys

Per-app signing key (never Nova's own signer, never in the payload):

```
$APK_SIGNING_DIR/   (default: $HOME/.nova-android/signing/)
  nova-app.keystore     (alias: nova-app, DN: CN=Nova Built App, O=Nova, C=US)
  ks.pass               (0600, two lines: storepass + keypass)
  fingerprint.txt       (SHA-256 of the certificate)
```

**G-3 rule:** If exactly one of `nova-app.keystore` / `fingerprint.txt` exists, the build refuses to sign. The key must be verifiable against its fingerprint record.

Release signing lineage: Harlem's held key (cert `88ab6132…aaed`), alias `nova-lineage`, pass with CR/LF stripped. Keys held in workshop; delete only on Harlem's word. Dev key never signs release.

Test mode (`APK_OUT_MODE=test`): signs with `nova-test.keystore` (alias `nova-test`, DN `CN=Nova TEST stamp`), output `*-TEST-STAMP.apk`.

Unsigned mode (`APK_OUT_MODE=unsigned`): no signing step; output `*-UNSIGNED.apk` for workshop hand-off.

---

## 4. Project intake (scaffold road, default)

The project dir must contain:
- `nova-apk.project` — marker file with `name=<app name>` and optional `shape=`
- `AndroidManifest.xml` — at project root

Manifest must declare (all required, read by sed at step 0):
- `package="..."`
- `android:versionCode="..."`
- `android:versionName="..."`
- `android:minSdkVersion="..."`
- `android:targetSdkVersion="..."`

**Namespace gate (G-2, scaffold road only):** Package must be `com.nova.agent` or under `com.nova.built.*`. Anything else is refused by name.

**Out-of-scope shape refusals (G-1):** Refused by name with the missing piece:
- Jetpack Compose (`androidx.compose` detected)
- AAR libraries (`.aar` files detected)
- Native/JNI code (`jni/` dirs or `.so` files detected)
- Annotation processing / kapt / Room / Hilt detected in Gradle files

---

## 5. Full road (`APK_ROAD=full`)

Env-gated addition. Intake takes ANY Android project:
- Gradle app-module layout (`app/src/main/...`) or plain root layout
- Staged into `build/apk-road-stage` (original never mutated; output lands in original project's `dist/`)
- Values Gradle keeps out of the manifest (applicationId/namespace, versionCode, versionName, minSdk, targetSdk) read from module `build.gradle` into staged manifest
- Namespace gate relaxes: any package allowed, including `com.nova.agent`
- Platform jar: highest the kit carries at or below targetSdk
- D8 dexes at project's own minSdk
- Writes `dist/handoff-facts.txt`
- Shape refusals (Compose/AAR/JNI/kapt) still stand

---

## 6. Ports (for ADB / NovaLink)

| Port | Purpose |
|------|---------|
| 17655 | Nova stream server (envelope jobs PC → phone) |
| 17656 | Powers terminal sync (phone pane ⇄ PC session) |
| 17660 | Powers web UI (local) |
| 17661 | Powers desktop UI (local) |

ADB TCP listener: port 5555. Connect: `adb connect <phone-tailnet-address>:5555`. Set `NOVA_ADB_SERIAL` for multi-device.

---

## 7. Pre-build test

```bash
python3 apps/phone-android/tests/test_phone_terminal_history_contract.py
```

Run from `/Users/aironthompson/combine`. Source checks cover wiring; device tests cover rendering and reconnection.

---

## 8. Build command

From `/Users/aironthompson/combine`:

```bash
bash apps/phone-android/assets/apk-build.sh <project-dir>
```

Default project dir is `.` if omitted. For the phone project:

```bash
bash apps/phone-android/assets/apk-build.sh apps/phone-android
```

Output lands in `dist/` (cleaned at start of each run).

---

## 9. Post-build verification

Every build must pass:
- `apksigner verify --verbose --print-certs <apk>`
- `zipalign -c -P 16 -v 4 <apk>`
- `aapt2 dump badging <apk>` — package, versionCode, versionName, minSdk, targetSdk must match manifest
- SHA-256 of local APK must match phone copy (if delivered)

Latest verified build (vc324): SHA-256 `eead17145541ce2fb2cda5bde5b4e1028cb165fca5d3027c4705f620ead9715d`, file `Nova-vc324-signed.apk`, copied to `/sdcard/Download/` on phone and Mac Downloads.

---

## 10. Delivery

Signed APK → phone `/sdcard/Download/Nova-vc<NNN>-signed.apk`. SHA-256 compared between local and phone. Installation requires a separate request + device approval flow. Never overwrite unrelated files during retry.

---

## 11. After build

Run from repo root:
```bash
bash tools/refresh-repository-knowledge.sh
```
Regenerates document index, generated code catalogs, text fallback bundle, and Graphify references.

---

**This file is the complete reference. Nova-Powers-CLI does not need to ask the user for any of the above.**