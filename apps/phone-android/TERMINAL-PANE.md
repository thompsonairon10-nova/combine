# Nova phone terminal pane

The phone source in this directory follows the local Nova v15.5.222
(vc314) project. The native terminal pane displays Powers and shell
session tabs. The PC terminal remains the source of mirrored output.

## History behavior

- Each tab stores its visible model and poll cursor together.
- Switching tabs invalidates the previous poll generation and starts
  polling the selected session.
- Only responses for the current generation and session are applied.
  The cursor advances after the corresponding lines are applied.
- Failed polls retry from the last accepted cursor. A fresh poll shows
  the recent tail; a detected server clear resets the local cursor.

## Verification

From the Combine root, run:

```sh
python3 apps/phone-android/tests/test_phone_terminal_history_contract.py
```

These four source checks cover lifecycle wiring. Kotlin compilation
also checks the synchronized source against the Nova Android toolchain.
Rendering and reconnection require device verification.

The source synchronization does not install an APK or change live MCP
connections, pairing, or credentials. APK build and signing remain in
the Nova workshop with its existing toolchain and private inputs.
