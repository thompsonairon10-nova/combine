# Phone and Mac routing

- On Android, Nova reads the foreground screen with phone_hands, action read. The accessibility service must be enabled.
- Powers checks ADB with phone_debug devices and phone_debug state. An authorized device is shown with state device. The ADB executable is discovered from configured paths or the Android SDK.
- Powers checks the existing link with phone_link status. To ask Nova to read the screen, use phone_link task with a read-only request. A screenshot uses the existing approval gate.
- On macOS, Powers uses run_command with the local shell and macOS desktop actions. Process listings use /bin/ps.
- Leave pairing, ADB authorization and connection settings unchanged when diagnosing a read.
- A connected link alone does not prove that the active screen can be read. Verify with a read on the device and report any blocked result.

ADB support is device independent. Any Android phone already authorized in ADB can be used. When multiple authorized phones are present, set NOVA_ADB_SERIAL to the intended device. The owner must authorize a new computer on the phone.

When Powers has authorized ADB access, use phone_debug for supported phone tasks without enabling Nova accessibility. Nova on the phone requires accessibility for its own screen controls. The working Nova source adds a shutdown guard; device verification is pending.

## Nova Linux ADB

The bundled ARM64 client is at `$APK_TOOLS_HOME/bin/adb`. Nova’s Linux PATH includes that directory. Nova can check `command -v adb`, `adb version` and `adb devices -l`, then use an already authorized device for supported diagnostics. A client binary alone does not authorize access to the phone. Android confirmations and existing approval gates still apply.
