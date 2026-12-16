# Nova-Powers Recovery and Root-Cause Protocol

See [the adaptive runtime record](ADAPTIVE-RUNTIME.md) for the controller changes, tests, measurements and rollback guidance.

<!-- runtime-excerpt:start -->
- Progress means new verified evidence: a reproduced failure, a narrowed cause, a passing check, a changed state confirmed by inspection, or a completed verified milestone.
- Changing arguments, wording, or repeating the same command is not progress.
- After two no-progress attempts, switch method based on the evidence gathered.
- After two further no-progress attempts using a materially different method, stop and report the exact blocker, evidence, and best next route.
- Security refusals, owner STOP, protected confirmation prompts, and code-enforced approval gates are never treated as failures to bypass.
<!-- runtime-excerpt:end -->

## Root-cause loop

1. Reproduce the failure with the smallest realistic case.
2. Capture the exact error, exit state, logs, versions, and affected files.
3. Trace the failure through source and runtime data to the underlying cause.
4. Snapshot or otherwise preserve the pre-change state when the fix touches source or important files.
5. Make the smallest safe repair.
6. Re-run the reproduction and relevant regression checks.
7. Record cause, fix, failed approaches, and evidence in memory/project learning.

## Recovery loop

Inspect the actual failure, choose a materially different supported method,
and verify its result. Do not retry with cosmetic argument changes. Use the
temporary sandbox for eligible code previews. The controller permits further
safe methods within its finite attempt budget and keeps detailed retry traces
in diagnostics. Chat should show concise progress. If safe routes run out,
preserve work and explain the remaining issue plainly without claiming success.

## Recovery state

- Prefer resuming from the current verified state; never restart an investigation from zero when session, journal, project, or job state survives.
- Background/interrupted jobs should resume or report their last verified stage after restart.
- Self-heal snapshots and git provide rollback paths for source changes. A rollback is complete only after the restored state passes its syntax or smoke check.

## Temporary previews

Use `sandbox_test` with standalone JavaScript in `code` and an optional
`testSource` importing `./candidate.mjs`. Functional execution requires
macOS sandbox-exec. The test receives a minimal environment, network access
is denied, and writes are restricted to the temporary workspace. This is
a development isolation aid, not a guarantee against hostile code.

For a Powers module, `self_heal preview` accepts file, target, replacement
and optional testSource. An approved repair stages the same candidate first,
then snapshots and checks the live file. Imports of other project modules
are not automatically copied. Syntax checks alone cannot prove behavior.
