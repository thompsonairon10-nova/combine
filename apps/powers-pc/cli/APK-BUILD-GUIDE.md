# APK Build Guide — how Nova builds, and how vc341 herself is built

There are TWO roads. Never mix them.

- **Road A — apps Nova builds for the owner, on this phone.**
  Scaffold project + the shipped no-Gradle pipeline
  (`assets/apk-build.sh`). Per-app signing on the phone for built
  apps (`$HOME/.nova-android/signing`), or `unsigned` / `test`
  stamp modes. This road packages OTHER apps.
- **Road B — Nova's own APK (e.g. vc341 / 15.5.249).**
  The workshop road on the Mac. Nova prepares and shows her work
  live; she never signs herself. The lineage signing key stays in
  the workshop. A signed build of Nova comes only from there.

---

## Road B — Nova's own APK (vc341)

**Canonical source:** `~/nova/project/` (manifest:
`com.nova.agent`, versionCode 341, versionName 15.5.249)

**Build entry:** `~/nova/build.sh`
- Refreshes generated knowledge first (graphify/document catalogs)
  when run inside a git checkout.
- Runs `tests/test_phone_terminal_history_contract.py` as a gate.
- Toolchain: `$NOVA_TOOLCHAIN` (default
  `~/workspace/nova-apk/toolchain`): jdk17, build-tools-extract
  android-14 (aapt2), build-tools-35 android-15 (zipalign,
  apksigner, d8), platform android-35, Kotlin 2.4.21, r8-9.1.57.jar
  in the toolchain root.
- Steps inside build.sh: resources → kotlinc (direct java
  invocation, daemon off) → javac → d8 (minSdk from manifest) →
  multi-dex packaging → zipalign `-P 16` → sign with build-tools-35
  apksigner ONLY → post-build badging must equal the manifest.
- Baked keys reach the build ONLY through the environment
  (`NOVA_BAKED_KEY_*`, generated Kotlin source under `build-out/`
  only, never the tree or a log). A build with no router key
  injected FAILS — a keyless "baked" build never ships by accident.
- Signing reads `NOVA_KEYSTORE` / `NOVA_KS_PASS` / `NOVA_KEY_PASS`
  / `NOVA_KEY_ALIAS` from the environment. Lineage identity:
  alias `nova-lineage`, certificate matches the installed lineage
  (verify against `~/workshop/installed-218.apk`).

**Sealed bake driver (the vc341 pattern):** `bake-vc341-run.py`
in the repo root. It keeps every secret in-process only (vault
decrypt in memory, pair-code inner secret decoded in memory),
prints gate lines only (lengths, status, BUILD OK/FATAL), does
the keytool signing preflight, runs `bash build.sh` in the
foreground, then verifies badging (versionCode/versionName) and
signer SHA-256 vs the installed-218 lineage reference. It ends
HELD: `BUILD OK + install-pending-owner-OK` — no install, no
launch, no pairing/token changes. OpenCode auto-seed is
intentionally skipped in the vc341 pattern.

**Manifest law:** `.NovaPowersPaneActivity` FIRST,
`.NovaMainActivity` activity-alias AFTER it. Alias-first was the
158/159 Samsung install refusal; fixed at 160, verified since.

**Verify every build:** apksigner v2+v3 + cert, zipalign pass,
aapt badging/launcher, alias-after-target, entry count, face
seats MD5 identical + shipped face match, source bundle SHA =
dex pin, all dex dexdump exit 0, size + MD5 reported. Live proof
is the owner's install + PC Powers running; the workshop never
claims it.

**Delivery:** signed APK → phone `/sdcard/Download/Nova-vc<NNN>-signed.apk`,
SHA-256 compared local vs phone. Delivery and installation are
separate: installation requires the owner's separate request and
the device approval flow. Never overwrite unrelated files on a
retry.

**"Show her work live" toggle (vc341, restored from vc332):**
the under-composer toggle writes the one setting
`NovaPhoneHands.LIVE_KEY` (`showWorkLive`); never-chosen defaults
ON, an explicit choice is preserved. ON: the live steps rail
stands in the chat while she works and the up-top doing-line
stands down. OFF: no rail/working line in chat; the up-top
doing-line runs alone. The settled record renders no step lines
beside her messages (owner order 2026-12-13 stands).

**Pre-build test:**
`python3 tests/test_phone_terminal_history_contract.py`
**Toggle contract test:**
`python3 tests/test_show_work_live_toggle_contract.py`

---

## Road A — apps Nova builds on the phone

**Pipeline:** `assets/apk-build.sh` — no Gradle, no network.
Packages ONE scaffolded project (`nova-apk.project` marker +
`AndroidManifest.xml`, framework Views/XML, Java and/or Kotlin,
plain `.jar` libraries in `libs/`) into a signed, verified APK.

9 steps: stage → aapt2 compile → aapt2 link → kotlinc (if `.kt`)
→ javac → d8 → assemble (jar uf) → zipalign `-P 16` → sign →
verify (apksigner, zipalign -c, aapt2 badging == manifest).
Success ends `DONE exit=0` only after step 9 passes.

**Toolchain** (`$APK_TOOLS_HOME`, default `$PREFIX/opt/android`):
`bin/{aapt2,aapt,zipalign,adb,fastboot}`,
`lib/{d8.jar,apksigner.jar,core-lambda-stubs.jar}`,
`platforms/android-{34,35}/android.jar`,
`kotlin/lib/{kotlin-compiler.jar,kotlin-stdlib.jar}` (Kotlin
2.2.21). Java from `$JAVA_HOME/bin` or PATH.

**Signing (per-app, never Nova's own signer):**
`$APK_SIGNING_DIR` (default `$HOME/.nova-android/signing`):
`nova-app.keystore` (alias `nova-app`), `ks.pass` (0600, two
lines), `fingerprint.txt`. G-3: keystore/fingerprint pair must
stand together or the build refuses to sign.

**Modes:** `APK_OUT_MODE=perapp|unsigned|test` (default perapp);
`APK_ROAD=scaffold|full`. Full road stages any Gradle/plain
project into the pipeline layout under `build/apk-road-stage`
(original untouched, output in `dist/`), reads Gradle-held
values into the staged manifest, relaxes the namespace gate,
writes `dist/handoff-facts.txt`.

**Gates (both roads refuse by name):** Jetpack Compose, AAR
libraries, native/JNI code, kapt/annotation processing. Scaffold
road namespace gate: package must be `com.nova.agent` or under
`com.nova.built.*`.

**Ports:** 17655 stream server · 17656 terminal sync · 17660 web
UI · 17661 desktop UI · ADB TCP 5555 (`NOVA_ADB_SERIAL` for
multi-device). Leave pairing, tokens and connection settings
untouched when diagnosing.

**After any source update or build:**
`bash tools/refresh-repository-knowledge.sh` from the repo root.

**This file is baked into Nova's phone catalog with the vc341
build. Nova does not need to ask the owner for any of the above.**
