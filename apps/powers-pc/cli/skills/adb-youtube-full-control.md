# ADB Full Control — YouTube Learnings + Proven Phone Spec

Date learned: 2026-12-19
Goal: Nova (in her Linux ADB) and Powers (on the Mac) have the same phone-control
capabilities, preserving existing pairing and Android permissions:

- Launch / control apps
- Tap / swipe / type / navigate
- Screenshots + screen read
- Install / update / uninstall APKs
- Transfer files phone <-> computer
- Execute ADB shell commands
- Verify by resulting screen / device state

## YouTube source set (verified by search)

YouTube watch pages require JavaScript in this build, so `web_fetch` cannot
read transcripts directly. Titles/IDs below were verified via YouTube search
results parsed in Nova Linux and DuckDuckGo. They are leads, not
transcript-verified claims.

1. Q9A02DfkG4U — How to CONTROL your Android Phone from your PC using ADB!
   https://www.youtube.com/watch?v=Q9A02DfkG4U
2. 65jRSHiZ_EE — Top 15 ADB Commands Every Android User Should Know (2025 / 2026)
   https://www.youtube.com/watch?v=65jRSHiZ_EE
3. uOPcUjVl2YQ — How to Install ADB and Fastboot on Windows/Mac/Linux
   https://www.youtube.com/watch?v=uOPcUjVl2YQ
4. s0YVhJbrCjE — Unlock Hidden Android Features with ADB Commands
   https://www.youtube.com/watch?v=s0YVhJbrCjE
5. owijYeRAlEw — How to use SCRCPY 2.0 | Control & Mirroring Android to PC
   https://www.youtube.com/watch?v=owijYeRAlEw
6. 0Anz2Y2O4Tk — How to use ADB and scrcpy to interact with your Android phone
   https://www.youtube.com/watch?v=0Anz2Y2O4Tk
7. 1WcYXpFCjFs — Android ADB Shell Tutorial
   https://www.youtube.com/watch?v=1WcYXpFCjFs
8. s5Dt5lR_6ms — How To Use ADB Shell For Beginners (Full Step-By-Step Guide 2026)
   https://www.youtube.com/watch?v=s5Dt5lR_6ms
9. mAB9th_NUvw — How to Connect ADB to Your Android Phone (USB and Wireless, 2026)
   https://www.youtube.com/watch?v=mAB9th_NUvw
10. _JjpbufTMew — Setting Up a Wireless ADB Connection with Android over WiFi
    https://www.youtube.com/watch?v=_JjpbufTMew

Additional IDs found in earlier searches:
GX0fAhY4Vb8, aVg1VXHO1jk, lVQbkV5yh28, IuYYjs83u_E, SgfWW51MMPY,
BHDh2z8s7U8, 9nwCyy9KTY8, xwdzlGd4bIc, cY81khS3l2E, k9r1... (see session notes)

## Capability checklist (learned pattern)

1. **Connection handling**
   - `adb version`, `adb devices -l` first — never guess a host/port.
   - Wireless: use the exact pairing endpoint/code and debug endpoint the
     owner supplies; do not guess.
   - Keep the ADB key inside the agent's own home (Nova Linux: `~/.android/`).

2. **Launch / control apps**
   - `adb shell am start -a android.settings.SETTINGS`
   - `adb shell monkey -p <pkg> 1`
   - Verify: `dumpsys window` / `mCurrentFocus`, or a following UI dump.

3. **Tap / swipe / type / navigate** (quote args, escape spaces)
   - Tap: `adb shell input tap x y`
   - Swipe: `adb shell input swipe x1 y1 x2 y2 <ms>`
   - Type: `adb shell input text '...'` — spaces as `%s` when unquoted
   - Navigate: `adb shell input keyevent 4` (back), 3 (home), 66 (enter), etc.

4. **Screenshots** (binary-safe, no shared-storage write needed)
   - `adb exec-out screencap -p > file.png`
   - Verify PNG header/size after capture.

5. **Screen read**
   - `adb shell uiautomator dump /data/local/tmp/win.xml`
   - `adb pull` or `adb shell cat` the dump, parse `text=` / `bounds=` fields.
   - Act only on what the fresh dump shows; re-read after every action.

6. **Install / update / uninstall APKs**
   - `adb install -r <apk>` — report the Success/Failure line verbatim.
   - `adb uninstall <pkg>`
   - Never claim "installed" from exit code alone; report the installer's line.

7. **File transfer phone <-> computer**
   - `adb push <local> <remote>`, `adb pull <remote> <local>`
   - Verify by content: cat / pull-back and compare.

8. **ADB shell**
   - `adb shell <cmd>` — getprop, wm size, pm list packages, dumpsys.

9. **Verify everything**
   - Every action is verified by resulting screen/state, never claimed
     from the command's exit alone.

## Proven on this phone (Nova Linux ADB, record 2026-12-19)

- `adb devices -l` sees `emulator-5554` SM-A166U, Android 17, 1080x2340.
- `adb shell getprop` / `wm` / `pm` work.
- Launch Settings via intent — exit observed.
- `input text` typed "i love you" into the Nova chat bar, 10/10 verified
  by uiautomator dump.
- File push/pull verified: pushed `~/NOVA_PUSHED_BY_NOVA.txt`
  ("NOVA_PUSH_FROM_NOVA_LINUX") and pulled back `~/nova_pull.txt`
  ("HELLO_FROM_NOVA_LINUX").
- Prior job log tail showed launch / pm verify / uninstall Success for
  `com.nova.built.helloworld`.

## Not yet proven fresh (stated plainly)

- New-APK install result reporting in a fresh run.
- Fresh screenshot delivery in a fresh run.
- `phone_hands` read — previously BLOCKED once with
  "ADB could not read current screen" in a worker record.

## Fix points for Nova / Powers / Combine / CLI sync

- Command quoting (spaces in `input text`, paths with spaces).
- Connection handling (pair/connect endpoints supplied, never guessed).
- Screenshot delivery (exec-out to a local file, verify bytes).
- Install result reporting (verbatim Success/Failure line).
- Preserve existing pairing and Android permissions on both sides.
