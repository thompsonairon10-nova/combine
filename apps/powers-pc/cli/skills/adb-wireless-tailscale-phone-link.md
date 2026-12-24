# Wireless ADB to Phone Over Tailscale (VERIFIED 2026-12-16)

## What this gives
Full ADB control of Harlem's Galaxy A16 (SM-A166U) with NO USB cable — works over WiFi or LTE mobile data via the Tailscale tunnel.

## Verified facts
- Phone Tailscale IP: 100.80.5.3 (device name: airons-a16-1, account airon804ny)
- Mac Tailscale IP: 100.109.8.46 (airons-macbook-pro)
- Tunnel ping: ~47ms
- Works over LTE (phone confirmed on gsm.network.type=LTE while reachable)
- USB serial (when cabled): R5GL66CH6NZ
- ADB binary: /Users/aironthompson/platform-tools/adb

## The route (enable wireless ADB)
1. Plug USB cable once. Run: adb tcpip 5555  (flips ADB to network mode)
2. Run: adb connect 100.80.5.3:5555
3. Verify: adb devices  → expect '100.80.5.3:5555  device' alongside USB
4. Unplug cable — wireless link stays.

## Recovery (after phone reboot drops it)
- If cable available: adb tcpip 5555 → adb connect 100.80.5.3:5555
- If no cable: check Tailscale first (tailscale status / tailscale ping 100.80.5.3), then use phone_link task or the phone's own Nova app to re-enable wireless debugging.

## Stability test (passed)
adb disconnect 100.80.5.3:5555 → sleep → adb connect 100.80.5.3:5555 → reconnects instantly.

## Gotchas on this Mac
- phone_debug/adb_action tools reject inline commands here; use run_command with the full adb path instead.
- Tailscale CLI ping syntax: 'tailscale ping <IP>' (no -c flag).
- Check tunnel health anytime: tailscale status

## Status of the phone (as verified)
Battery ~34%, model SM-A166U, on LTE. Tailscale app installed + signed in on phone.