# Adaptive runtime engineering record

## Architecture

Nova owns the phone task and its verification. Powers provides PC tools
through the existing controller. The runtime changes extend that controller;
no competing task worker or new connection service is introduced.

## Implemented

| Area | Implementation | Verification |
| --- | --- | --- |
| Recovery | `nova-recovery.mjs` and controller method gates | Unit and simulated controller tests |
| Execution lanes | `nova-runtime-policy.mjs` selects fast, work or deep budgets and effort | Policy tests |
| Resource limits | CPU and memory pressure reduce parallel read capacity | Policy tests |
| Context | Relevant fact selection, per-conversation summary cache | Selection tests; live model quality untested |
| Job state | `nova-job-state.mjs` stores atomic checkpoints and reserves request IDs | Temporary-directory and controller tests |
| Retrieval | `nova-rag.mjs` reuses unchanged chunks, fingerprints source paths and excludes credential files | Offline retrieval test |
| Cancellation | Job and caller abort signals are combined | Offline cancellation test |

Explicit reasoning settings take precedence over automatic lane effort.
The selected model and provider are preserved. Recovery escalates after
two failures and can return to its original lane after verification.

An interrupted job may have performed its last action before its receipt
was saved. Startup surfaces its checkpoint for reconciliation and avoids
automatically replaying uncertain side effects. A repeated request ID
returns the saved status. Reusing it for different input is refused.
Legacy records without a process ID require manual review.

## Verification

Run `node --test tests/*.test.mjs` and
`node --check nova-powers.mjs`. Run the smoke suite with an isolated
home and network access disabled. The controller tests use a simulated
model response and temporary files.

The earlier recovery microbenchmark measured 311.93 ms before and
253.31 ms after for 100,000 tracker pairs. This measures that isolated
operation only. It does not establish end-to-end speed or battery gains.
Run `node tests/recovery-benchmark.mjs aa78d5d` to repeat it.

## Remaining limits

Semantic embedding retrieval, automatic cross-device reconciliation,
phone thermal and battery scheduling, live model routing quality and
long-running device behavior remain unverified or incomplete. The local
retrieval implementation uses lexical ranking and rank fusion. A saved
job requires review before a side-effecting action is resumed.

Live pairing, MCP, credentials and installed apps were left untouched.
No release was signed or installed.

## Rollback

Preserve unrelated local edits and revert the specific runtime commits
on a clean branch. Re-run the tests above. Review any saved job records
before resuming work. The earlier starting commit was `aa78d5d`.

## Files changed in this phase

`nova-powers.mjs`, `nova-runtime-policy.mjs`, `nova-job-state.mjs`,
`nova-rag.mjs`, the controller, job-state, runtime-policy and retrieval
tests under `tests/`, and this README. Existing recovery tests remain
in the repository.

## Mac terminal mirror model selection

The default phone Powers tab sends model selections through the existing
control intake. Powers stores the validated selection locally and the Mac
terminal and intake worker read new revisions before their next request.
Independent Powers tabs keep their own selection. Plan steps are formatted
from text fields, with an explicit unavailable label for malformed steps.

The running Powers terminal and intake worker must load the updated source
before this behavior takes effect. Existing mirrored history remains intact.

Direct Mac CLI tool calls also write short start and finish markers to the terminal mirror. The phone uses these markers for its live step bubble. Tool arguments are excluded.
