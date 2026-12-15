# Build and delivery log

Record verified passes, failures, evidence and recovery steps here. Keep
credentials, private keys and pairing data out of this log.

## 2026-12-15 — Nova vc315

### Passed
- Built package `com.nova.agent`, version code 315, version 15.5.223.
- Signed through the Powers workshop configuration with the existing lineage
  identity. Android signature verification passed for v2 and v3. The signer
  matched the saved installed-218.apk reference.
- ZIP integrity and alignment checks passed. Embedded phone source matched
  the updated NovaMainActivity, NovaDeliver and NovaSettingsMore files.
- Powers tests passed 15/15. Combined focused tests passed 7/7.
- Local signed APK SHA-256
  `7f0feb1055588c92bb0d5e3dec48989d87fd614782577d4599417f2d3d3123a4`.
  The computer Downloads copy matched.

### Failed or unverified
- The initial ADB delivery failed. A retry reported all bytes pushed,
  then EOF while waiting for the copy response. After reconnecting, the
  destination file size matched 891236407 bytes. Checksum attempts exited
  with ADB status 255, so file integrity on the phone remains unverified.
- No installation was attempted. The actual installed phone signer was not
  checked. No pairing or MCP configuration was changed.

### Next procedure
- When the phone reconnects through its existing authorized route, check for
  the APK in Downloads and compare its SHA-256. If absent or incomplete,
  retry delivery without overwriting unrelated files, then verify the hash.
- Keep delivery and installation separate. Record the verified result here.

## 2026-12-15 — Nova vc316

### Passed
- Built `com.nova.agent` version 15.5.224, code 316. Kotlin, Java,
  D8, signing and post-build gates completed.
- Android signature verification passed for v3 with the same certificate
  as vc315. ZIP CRC, embedded manifest and the packaged delivery rule passed.
- The Powers UI status-probe fix from the Codex handoff was already present
  in Powers and Combine. Added isolated regression tests for healthy,
  unhealthy and failed probes in both source trees. All six checks passed.
- Local APK SHA-256
  `0b23698c20c8aa41f5093d114a45030ab6eb9a4e55e7dea47b585524b3b621a7`.
  The signed APK was copied to the computer's Downloads folder.

### Delivery
- The first attempt found no authorized phone. A later retry succeeded to
  `/sdcard/Download/Nova-vc316-signed.apk`. The phone SHA-256 matched the
  local signed APK.
- No installation was attempted. No pairing or MCP settings were changed.
  Installation requires a separate request and the device approval flow.

## 2026-12-15 — Nova vc317 terminal picker and bubble

### Passed
- Found vc316 installed on the phone. The Powers Terminal showed raw
  `[object Object]` plan entries and the model picker sent selections through
  the task intake as ordinary prompts.
- Corrected plan text handling and routed default-tab model selections through
  validated local control state. The Mac CLI and intake worker read revisions
  before the next request. Independent tabs do not follow the default selection.
- Added mirror-only step markers for direct Mac CLI tool calls. The existing
  phone bubble displays the current tool action and clears on completion.
- Powers tests passed 23/23. Isolated model-selection integration passed.
- Signed vc317 (15.5.225) passed build gates, ZIP integrity and Android v3
  signature verification. The signer matches vc316.
- Phone Downloads received `Nova-vc317-signed.apk`; its SHA-256 matched
  `7b02a7463fda3b2304a9c07e8c11a7cef4dca77c04bb0f5a605454acea63e425`.

### Remaining
- The APK was delivered, and installation was not attempted. The running Mac
  Powers terminal and intake worker must load the updated source. Their live
  behavior has not been tested. Existing historical output remains unchanged.
- No MCP pairing or connection settings were changed.
