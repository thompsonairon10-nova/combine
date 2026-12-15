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
