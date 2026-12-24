# Screen Control / Mirroring — scrcpy on Harlem's Mac (VERIFIED 2026-12-16)

## What's installed
- scrcpy v5.1 at `/Users/aironthompson/.scrcpy/scrcpy` (permanent, x86_64 macOS build)
- Alias added: `alias scrcpy="/Users/aironthompson/.scrcpy/scrcpy"` in ~/.zshrc — type `scrcpy` in any terminal
- Bundle includes its own adb; system adb at /Users/aironthompson/platform-tools/adb

## Verified launch route (wireless, no cable)
- Phone is connected via ADB over Tailscale (see skill: adb-wireless-tailscale-phone-link)
- Launch: `nohup /Users/aironthompson/.scrcpy/scrcpy -s 100.80.5.3:5555 --window-title 'A16 Wireless' > /tmp/scrcpy.log 2>&1 &`
- Scrcpy pushes its server jar to the phone automatically (8.2 MB/s observed) and opens a real macOS window
- Verified: pgrep shows process, log shows "[server] INFO: Device: [samsung] SM-A166U", 0 errors, System Events sees window "A16 Wireless"

## Verification commands
- `pgrep -fl 'scrcpy -s'` → process alive
- `grep -c 'ERROR\|FATAL' /tmp/scrcpy.log` → 0
- `osascript -e 'tell application "System Events" to tell (first process whose name is "scrcpy") to get name of front window'` → window title

## How it was installed (no Homebrew on this Mac!)
1. Download: `curl -sL -o /tmp/scrcpy.tgz https://github.com/Genymobile/scrcpy/releases/download/v5.1/scrcpy-macos-x86_64-v5.1.tar.gz`
2. Extract: `tar xzf /tmp/scrcpy.tgz` then `mv /tmp/scrcpy-macos-x86_64-v5.1 ~/.scrcpy`
3. For ARM Macs use the aarch64 build instead
4. Check latest: `curl -sI https://github.com/Genymobile/scrcpy/releases/latest | grep -i location`

## Options worth knowing
- `--audio` — mirror phone audio too
- `--turn-screen-off` — mirror while phone screen is dark
- `--max-size 1024` — reduce resolution for weaker LTE links
- Ctrl+H = Home, Ctrl+B = Back inside the mirror window

## Gotchas
- No sudo available for /usr/local/bin symlink — alias route works
- scrcpy kills its server cleanly when the window closes; if adb link drops, reconnect adb first (see wireless skill), then relaunch
