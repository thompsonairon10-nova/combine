# Build / sign / verify — how it was done

## Current source sync

The phone project under `apps/phone-android/` was synchronized from the local Nova v15.5.222 (vc314) source. The source-only terminal-history checks run with `python3 apps/phone-android/tests/test_phone_terminal_history_contract.py`. Kotlin compilation was checked using the Nova toolchain with temporary output. No APK was installed or signed for this sync. Device rendering and reconnection remain unverified.

## Earlier build records

1. Builds 157-171, versionCode follows freeze/delivery order (vc250→vc264), never lane number.
2. Manifest law: `.NovaPowersPaneActivity` FIRST, `.NovaMainActivity` activity-alias AFTER it.
   Alias-first was the 158/159 Samsung install refusal; fixed 160, verified every build since.
3. Full builds: tree `build.sh`, toolchain `~/workspace/nova-apk/toolchain`, linux-payload.zip
   868,247,161 bytes carried in assets (not in repo), source bundle regenerated + pin stamped.
4. Asset-only builds (170/171) repack/resign prior APK: patch binary manifest versionCode/
   versionName in place, dex source-pin SHA + VERSION_CODE int, fix dex SHA-1/Adler32,
   source bundle INDEX/manifest updated (zip-comment nonce so bundle SHA sorts into dex
   string_ids slot), zipalign -P 16, sign.
5. Signing: Harlem's held lineage key (cert 88ab6132…aaed), alias nova-lineage, pass CR/LF
   stripped, temp copies deleted. Keys held in workshop, delete only on Harlem's word.
   Dev key never signs release. No keys/pass/tokens in repo or sends.
6. Verify every build: apksigner v2+v3 + cert, zipalign pass, aapt badging/launcher,
   alias-after-target xmltree, entry count, face seats MD5 identical + shipped face match,
   source bundle SHA = dex pin, all dex dexdump exit 0, size + MD5 reported.
   Live proof = Harlem's Samsung install + PC Powers running; workshop never claims it.
