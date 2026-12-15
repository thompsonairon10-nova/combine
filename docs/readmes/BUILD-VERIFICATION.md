# Build verification vc324

## Result

The Android build is version 15.5.232, version code 324. The signed APK passed its build gates, archive integrity checks and version checks. Its signing lineage matched the previously delivered build. The APK was copied to Mac Downloads and phone Downloads, and both copies matched the build SHA-256.

SHA-256: `eead17145541ce2fb2cda5bde5b4e1028cb165fca5d3027c4705f620ead9715d`

The phone file is `/sdcard/Download/Nova-vc324-signed.apk`. The APK was not installed. No pairing was changed.

## Checks that passed

- Powers runtime, recovery, document and Power-10 tests passed. Desktop input validation and preference/checkpoint tests passed in both Powers and Combine.
- The macOS helper type-checked. The viewer scripts parsed and isolated JPEG frame validation passed.
- Generated JavaScript catalog text matched the indexed text in each repository. The compiled Android catalog matched 467 original documents.
- Android compilation, source scanning, signature verification and the post-build bridge census passed.
- Graphify refreshed the source graphs and explicit document references in all three repositories. Its extractor reported partial parsing for some existing source files and skipped unsupported formats.

## Failures and corrections

- A compressed Kotlin catalog triggered the high-entropy source scan. The generator now writes readable Kotlin text for eligible documents and leaves the source scanner enabled.
- The bridge census found a retired component name in a compiled document string. Documents containing retired identifiers remain in the text fallback and are excluded from the Kotlin catalog. The census remains unchanged.
- The Powers commit hook flagged file names adjacent to hashes in the generated JavaScript catalog. The catalog now keeps readable text and uses hashes from the document index. The catalog passed the secret scan.
- The final APK build passed both Android checks.

## Device verification still needed

The APK was delivered to Downloads. Installation, camera preview, desktop takeover, screen sharing and macOS permissions were not exercised on the live devices. The updated Powers display service must be running for its new controls and local phone viewer to be available. Voice capture latency was reduced in source and was not measured on live audio.

These notes were written after the build and will enter the document catalogs on the next refresh and build.
