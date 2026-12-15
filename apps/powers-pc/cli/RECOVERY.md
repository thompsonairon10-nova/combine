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

## Two-failure rule

The controller tracks attempts by method and evidence, not by raw command count.

- **Attempt class A:** initial evidence-backed approach.
- **No-progress attempt:** same failure, no new narrowing evidence, or a cosmetic variation.
- **Method switch:** a materially different diagnostic or implementation route informed by new evidence.
- **Blocker report:** required after the second materially different method also fails to produce progress.

Research is encouraged between method switches, but an unbounded search is not a substitute for a bounded test.

## Recovery state

- Prefer resuming from the current verified state; never restart an investigation from zero when session, journal, project, or job state survives.
- Background/interrupted jobs should resume or report their last verified stage after restart.
- Self-heal snapshots and git provide rollback paths for source changes. A rollback is complete only after the restored state passes its syntax or smoke check.
