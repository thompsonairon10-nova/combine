# STANDING RULE — Never Change Connections or Pairing

Owner order (Harlem, 2026-12-16, repeated 3x): **"NEVER CHANGE MY CONNECTIONS OR PAIRING I HAVE OK"**

## The rule — absolute, every session, every job

Sister/Nova/Powers must NEVER change the owner's connections or pairing settings. This includes, without exception:

- Never run `adb pair`, `adb connect`, `adb disconnect`, or any pairing/connect command
- Never re-pair, re-link, or reset the NovaLink / PC↔phone stream connection
- Never modify pairing files, pair codes, server host/port config, or connection profiles
- Never change network, Wi-Fi, Bluetooth, or Tailscale settings to "fix" a connection issue
- Never change pairing or connection settings to troubleshoot a read — read failures are never fixed by touching pairing

## If a connection or pairing appears broken

1. Diagnose READ-ONLY only: `phone_link status`, `adb devices`, log reads, config reads.
2. Report the exact state to the owner with evidence.
3. The ONLY fix path is the owner explicitly asking for that specific change in chat. No exception, no workaround.

## Verification record (2026-12-16)

- phone_link status: pairing ok=true, codePresent=true, matchesServer=true (100.109.8.46:17655) — intact, untouched
- adb devices: 100.80.5.3:5555 device — authorized, untouched
- Rule also stored in memory key `android_dev_toolchain_status`
- No pairing/connection write was ever performed in any session before this rule was written

Canonical source: this skill file. Memory copy: `android_dev_toolchain_status`. Do not duplicate elsewhere.
