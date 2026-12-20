# NovaPhone One-Command APK Build & Install (`./build-apk`)

## 1. One-Command Build
- `~/nova/build-apk` (backed by `~/nova/build-apk.py`)
- Build + verify only (install HELD): `cd ~/nova && ./build-apk`
- Build + verify + install (only on owner approval): `cd ~/nova && ./build-apk --install`

### What `./build-apk` does automatically
1. Reads `versionCode` and `versionName` from `project/AndroidManifest.xml`.
2. Runs `python3 tests/test_phone_terminal_history_contract.py` if `NovaMainActivity.kt` changed.
3. Loads secrets from `~/.nova-cli/memory/vault.json` in-process (OpenRouter + signing + ElevenLabs) — never prints values.
4. Decodes the inner pairing secret from `pair-code.txt`.
5. Skips the OpenCode seed (`NOVA_SKIP_OPENCODE_BAKE=1`) so pairing is untouched.
6. Adds `~/platform-tools` (`adb`) and JDK to `PATH`.
7. Runs `keytool` signing preflight before compiling.
8. Runs `bash build.sh` with env vars only.
9. Verifies `aapt2 dump badging` == manifest and `apksigner verify --print-certs` matches installed lineage cert (`88ab613295794b99…`).
10. Installs only with `--install`; otherwise prints `HELD` and stops.

## 2. Manual Checklist
1. `git -C ~/nova status --short`
2. Bump `android:versionCode` (+1) and `versionName` patch (+1) in `project/AndroidManifest.xml`.
3. For terminal changes: `python3 tests/test_phone_terminal_history_contract.py`.
4. Run `./build-apk` (never bare `bash build.sh`, which fails at `NOVA_BAKED_KEY_OPENROUTER`).
5. Poll `build-out/build-apk-vcNNN.log` (never start a duplicate).
6. Verify badging + signer (`aapt2` & `apksigner`).
7. Install only on explicit owner approval.

## 3. Secrets & Signing Locations (paths/names only)
- **OpenRouter key**: vault entry `openrouter_api_key` in `~/.nova-cli/memory/vault.json`
- **Lineage signing password**: vault entry `nova-lineage-keystore` / `~/workshop/keys-2026/nova-lineage-2026.pass` (installed cert `88ab613295794b99…`)
- **Never use**: `~/.nova-cli/workshop-pass.txt` (stale)

## 4. Verify & Install Commands
```sh
TC=~/workspace/nova-apk/toolchain
$TC/build-tools-35/android-15/aapt2 dump badging ~/nova/build/Nova-parity-dev.apk | grep -oE "versionCode='[0-9]+' versionName='[^']+'"
$TC/build-tools-35/android-15/apksigner verify --print-certs ~/nova/build/Nova-parity-dev.apk | grep SHA-256

adb devices
adb -s <serial> install -r ~/nova/build/Nova-parity-dev.apk
adb -s <serial> shell dumpsys package com.nova.agent | grep -E "versionCode|lastUpdateTime"
adb -s <serial> shell pidof com.nova.agent
adb -s <serial> logcat -d -t 200 | grep -c "FATAL EXCEPTION"
```

## 5. Standing Rules
- Ports: `17655` (pairing), `17662` (Powers terminal), `17660` (fancy web UI). Never rebind.
- Pairing/connection untouched unless explicitly ordered.
- Never print or commit secret values.
