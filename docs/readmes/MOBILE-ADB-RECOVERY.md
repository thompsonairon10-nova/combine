# Mobile ADB recovery

## Verified on December 15, 2026

The phone was reachable from the Mac over its existing Tailscale connection with Wi-Fi off and mobile data on. ADB reported the device as connected and a shell command returned successfully. NovaLink on port 17655 remained connected through its existing tunnel.

This ADB session used TCP port 5555. Android reported that the listener was bound to all interfaces and that ADB key authentication was enabled. Tailscale protects traffic inside its tunnel. The ADB TCP listener itself has no transport encryption, and devices on a reachable LAN can attempt to connect if Wi-Fi is enabled.

## Reconnect and check

1. Keep the existing Tailscale connection active and confirm the phone is using the intended network.
2. If the existing ADB TCP listener is still running and the Mac is already authorized, use `adb connect <phone-tailnet-address>:5555`.
3. Run `adb devices -l`, then `adb -s <phone-tailnet-address>:5555 shell echo ADB_OK`.
4. Check NovaLink separately. Its pairing and port 17655 are independent of ADB.

Android may stop TCP mode after a reboot. Re-enabling it changes the debugging listener and requires owner approval. Prefer Android's supported Wireless Debugging with TLS where available. Do not expose ADB to the public internet or assume a wildcard listener is restricted to Tailscale. Review the device's network reachability and tailnet access rules before enabling TCP mode.

## Recovery boundaries

Keep pairing codes, private keys, device identifiers and credentials in their approved stores. This note contains no live addresses or secrets. Preserve the existing local rollback references during cleanup. Verify the current connection before making any changes.
