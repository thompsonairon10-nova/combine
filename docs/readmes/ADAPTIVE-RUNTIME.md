# Adaptive runtime work

Nova retains task ownership on Android. Powers provides PC-side tools
and execution. The existing reach and pairing architecture is preserved.

## Android recovery

`apps/phone-android/src/com/nova/agent/NovaLoopRecovery.kt` now keeps
the failure streak when error wording changes without a measured state
change. A measured state change can still establish progress. The focused
changed-error case passed against compiled Kotlin classes.

The broader host fixture had four failures in this test setup. The same
four failures occurred on the original baseline, including target parsing,
wall/refusal handling and the round-cap source check. These remain open.

The source change is also in the local canonical Nova checkout. Its fixture
was updated in `tests/fixtures/LoopRecoveryFixture.kt` there.

## Powers

The canonical Nova-Powers-CLI checkout owns the controller and recovery
module. Its adaptive runtime engineering record documents the changes,
benchmarks, test results and rollback instructions. The PC server and
terminal-sync components in Combine remain separate from that controller.

## Limits

Live phone behavior, model routing, connection interruption, battery,
thermal and endurance checks remain untested. No APK was installed and
no live connections or pairing settings were changed.

## Change inventory

Starting Combine commit `cf5279a1672611568f76fe470a911dd863467548`.

- `apps/phone-android/src/com/nova/agent/NovaLoopRecovery.kt` — retain
  failure streaks when only diagnostic text changes.
- `README.md`, `docs/readmes/README.md` and this file — link the runtime record.

The canonical Nova checkout also updates
`project/src/com/nova/agent/NovaLoopRecovery.kt` and
`tests/fixtures/LoopRecoveryFixture.kt`. Its starting commit was
`2567494f2440d01d98dd4f166586a934d3a406a2`.

To roll back, revert the specific runtime commit in each repository after
preserving unrelated local changes. Recompile the phone source and run the
recovery fixture in the canonical Nova toolchain. Device testing is still
needed before any release.

## Follow-up verification

The synchronized Android recovery source also normalizes a path that
already includes the shell working directory and leaves killed-shell
walls out of the failure streak. The canonical Nova host fixture passed
58 checks against freshly compiled production classes.

Powers now selects bounded execution budgets, limits parallel reads under
resource pressure, scopes context summaries to their conversation and
records job checkpoints. Interrupted jobs are surfaced for reconciliation
before any uncertain action is replayed. See the canonical Powers
`ADAPTIVE-RUNTIME.md` for tests and limits.

No phone installation, live connection test or pairing change was made.

## Context compressor and reusable skill

Powers compacts older tool receipts before context fitting while keeping
recent output and the original conversation intact. The Nova skill
`adaptive-runtime-memory` and the Powers skill of the same name describe
relevant memory retrieval, bounded recovery and verified experience records.
Private memory records and credentials are excluded from the source sync.

## vc315 signed build

The vc315 APK was built from the phone source and signed through the Powers
workshop signing configuration using the existing lineage identity. Android
signature verification passed for v2 and v3. The signer matches the saved
installed-218.apk reference. The actual phone installation was not inspected
or changed. The APK was delivered separately and is not stored in Git.

SHA-256: `7f0feb1055588c92bb0d5e3dec48989d87fd614782577d4599417f2d3d3123a4`

Signing requires the matching lineage keystore and a securely configured
password on the workshop computer. Keep both outside the repositories.
