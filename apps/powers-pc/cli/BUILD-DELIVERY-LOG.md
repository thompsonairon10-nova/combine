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

### Delivery pending
- ADB reported no unique authorized phone when delivery was attempted.
  No vc316 transfer or installation was performed. Retry through the existing
  authorized connection when the phone is reachable and verify the checksum.
- No pairing or MCP settings were changed. Installation requires a separate
  request and the device approval flow.
