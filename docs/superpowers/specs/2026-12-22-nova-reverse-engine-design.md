# Nova Reverse Engineering Engine — Design Document

**Date:** 2026-12-22
**Status:** Draft — pending owner approval
**Repo:** Combine (`/Users/aironthompson/combine`)
**Approach:** C (Hybrid — new module extending existing infrastructure)

---

## 1. Intent and Why

Build a production-quality Reverse Engineering, Binary Analysis, Security Auditing, and Advanced Diagnostics Engine into Nova-Powers CLI. NovaPhone and Combine access it through existing authorized interfaces. The engine must execute real analysis, not placeholders or demos.

The `rea` binary already exists as a read-only static diagnostic backend (MCP tools `nova_rea_capabilities` / `nova_rea_diagnostic`). This design extends it with per-backend adapters (FLOSS, Binwalk, JADX, Ghidra, Rizin, LLDB, GDB, Frida, etc.) so every supported file type gets a real backend, not just what `rea` provides.

---

## 2. Goals, Non-Goals, Anti-Goals

### Goals
- CLI commands: `nova reverse doctor | tools | capabilities | identify | inspect | strings | decompile | apk | compare | debug | firmware | audit | report | status | cancel`
- MCP tools mirroring each CLI command
- Real backend execution with structured evidence (PENDING/RUNNING/PASS/FAIL/BLOCKED/UNSUPPORTED/CANCELLED/VERIFY)
- Backend discovery that reports installed / verified / unavailable / unsupported / license-required accurately
- Read-only by default; runtime attachment requires explicit approval
- Resource controls (memory/CPU budgets, timeouts, sequential heavyweight, cancellation, cleanup)
- SisterMind integration for verified findings and fingerprints
- Self-Heal integration for diagnostic repair (snapshot → repair → verify → rollback)
- NovaPhone and Combine access through existing interfaces (no new protocol, worker, or daemon)
- Preserve NovaLink/Tailscale/ADB/pairing/reconnection/Build 332 behavior
- No APK build or install during implementation

### Non-Goals
- No new AI agent or model
- No changes to model routing
- No action cards or UI modifications
- No credential exposure
- No exploitation of findings
- No automatic source modification from binary findings alone

### Anti-Goals (what would make this a failure even if technically working)
- Reporting an unavailable backend as operational
- Fabricating tool output or successful execution
- Terminating owner services/inference without authorization
- Duplicate of existing engines/capabilities

---

## 3. Constraints

- Single-worker architecture (no new daemon, worker, or connection protocol)
- Intel Core i7-4980HQ, 16 GB RAM, Intel macOS, AVX2/FMA, no dedicated GPU
- Windows-only / Linux-only / commercially licensed tools remain optional backends
- Hardware and OS detection required
- Memory-pressure monitoring, CPU/memory budgets, execution timeouts
- Sequential heavyweight analysis (no parallel heavyweights)
- Argument arrays (no shell interpolation)
- Isolated temporary workspaces with cleanup
- Original input files preserved
- No unverified executable downloads, no unnecessary admin privileges
- `docs/superpowers/specs/` committed by path only (`git add -- "<path>"`)

---

## 4. Approaches Considered

| Approach | Description | Trade-off | Verdict |
|----------|-------------|-----------|---------|
| **A: Extend MCP `nova_rea_*` only** | Add MCP tools + CLI commands directly in `nova-powers-mcp.mjs` / `nova-powers.mjs` | Fastest but no unified execution engine; logic scattered | Rejected — lacks unified engine modules |
| **B: Standalone `nova-reverse.mjs`** | New module with own backend adapters, execution engine, CLI registration | Self-contained but duplicates job-state/approval/self-heal/debugger patterns | Rejected — duplicates existing infrastructure |
| **C: Hybrid `nova-reverse.mjs`** (selected) | New RE engine module reusing existing job-state, approval, self-heal, debugger, SisterMind, TOOL_CATALOG, NovaCapabilities | Extends without replacing; unified evidence contract; registers into existing catalogs | **Selected** |

---

## 5. Architecture and Integration Points

### 5.1 New module: `combine/apps/powers-pc/cli/nova-reverse.mjs`

Exports:
- `NovaReverseEngine` — core engine class
- `reverseActions(act)` — CLI action dispatcher (called from `nova-powers.mjs` `executeAction()`)
- `reverseMcpTools()` — MCP tool definitions (merged into `nova-powers-mcp.mjs`)

### 5.2 Module structure

```
cli/nova-reverse.mjs           # Core engine + adapters + CLI dispatcher
cli/nova-reverse-adapters.mjs  # Per-backend adapter wrappers (rea, floss, binwalk, jadx, ghidra, rizin, lldb, gdb, frida, die, pe-bear, dnspy, cutter, x64dbg, pwndbg)
cli/nova-reverse-evidence.mjs  # Evidence contract (structured result schema, state machine)
cli/nova-reverse-selection.mjs # Deterministic capability-selection layer
cli/nova-reverse-resources.mjs # Hardware detection, memory/CPU budgets, timeouts, temp workspace
cli/nova-reverse-security.mjs  # Read-only enforcement, path validation, secret redaction, prompt-injection resistance
```

### 5.3 Integration points (existing, reused without modification)

| Existing Module | How RE Engine Uses It |
|-----------------|----------------------|
| `nova-tool-catalog.mjs` (`TOOL_CATALOG`) | Register `reverse_*` tool names |
| `nova-capabilities.mjs` (`NovaCapabilities`) | Capability discovery, backend availability |
| `nova-job-state.mjs` (`fingerprint`, `requestJobId`, `readJobRecord`, `writeJobRecord`) | Task IDs, job records, fingerprints |
| `nova-approval.mjs` (`mintApproval`, `verifyApproval`, `consumeApproval`) | Runtime attachment approval |
| `nova-self-heal.mjs` (`snapshot`, `syntax`, repair/rollback) | Diagnostic repair integration |
| `nova-debugger.mjs` (`NovaDebugger`) | Reuse for Node/Python debugging (runtime diagnostics module) |
| `nova-mind.mjs` (`SisterMind`) | Store verified findings, fingerprints, failure patterns |
| `nova-runtime-policy.mjs` (`executionLane`, `runtimeBudget`) | Memory/CPU budgets, lanes |
| `nova-engines.mjs` (`SisterEngines`) | Register `reverse` as a named engine |
| `nova-router.mjs` (`classifyRoute`, `routeTask`) | Route natural-language reverse-engineering requests |
| `nova-powers-mcp.mjs` | Add MCP `nova_rea_*` tools mirroring CLI commands |
| `nova-powers.mjs` (`executeAction`) | Add `reverse_*` action cases |

### 5.4 Evidence contract (every result)

```
{
  taskId: string,
  operation: string,
  backend: string,
  backendVersion: string | null,
  inputFingerprint: string (sha256),
  state: PENDING|RUNNING|PASS|FAIL|BLOCKED|UNSUPPORTED|CANCELLED|VERIFY,
  exitCode: number | null,
  durationMs: number,
  findings: any,
  evidenceRefs: string[],
  confidence: number (0-100),
  limitations: string[],
  resourceUsage: { peakMemMb?: number, cpuSeconds?: number } | null,
  errors: string[],
  blockers: string[],
  recommendedNextAction: string | null
}
```

### 5.5 Tool selection (deterministic)

| Input type | Primary backend | Fallback |
|------------|----------------|----------|
| Unknown file | Detect It Easy | `rea` inspect |
| Android APK | JADX | `rea` inspect |
| Native executable (macOS) | Ghidra / Rizin | `rea` inspect |
| Native executable (Linux) | Ghidra / Rizin | `rea` inspect |
| Windows PE | PE-bear | `rea` inspect |
| .NET assembly | dnSpyEx | `rea` inspect |
| Firmware | Binwalk | `rea` inspect |
| Hidden strings | FLOSS | `strings` |
| Authorized runtime investigation | Frida | LLDB/GDB |
| Binary comparison | `rea` compare | per-backend compare |
| macOS crash | LLDB | GDB |
| Linux crash | GDB / Pwndbg | LLDB |

---

## 6. CLI Commands

All commands return JSON (`--json`) or human-readable. All accept `--timeout`, `--cancel <task-id>`.

| Command | Purpose | Backend | Approval |
|---------|---------|---------|----------|
| `nova reverse doctor` | Backend discovery & status | — | No |
| `nova reverse tools` | List available analysis backends | — | No |
| `nova reverse capabilities` | RE engine capability report | — | No |
| `nova reverse identify <file>` | File format/arch/compiler ID | Detect It Easy / rea | No |
| `nova reverse inspect <file>` | Static artifact inspection | rea / Ghidra / Rizin | No |
| `nova reverse strings <file>` | String extraction | FLOSS / strings | No |
| `nova reverse decompile <file>` | Decompilation | Ghidra / JADX / dnSpyEx | No |
| `nova reverse apk <apk>` | APK manifest/permission/DEX analysis | JADX | No |
| `nova reverse compare <old> <new>` | Binary/APK comparison | rea compare | No |
| `nova reverse debug <program>` | Runtime debugging (authorized) | LLDB / GDB / Frida | Yes |
| `nova reverse firmware <file>` | Firmware analysis | Binwalk | No |
| `nova reverse audit <file>` | Defensive security audit | Multiple backends | No |
| `nova reverse report <file>` | Structured evidence report | — | No |
| `nova reverse status` | Job/task status | — | No |
| `nova reverse cancel <task-id>` | Cancel running task | — | No |

---

## 7. Execution Sequence (per spec)

1. Inspect existing architecture ✅ (done)
2. Record baseline and create recovery snapshot
3. Verify upstream tools and licenses
4. Implement backend discovery
5. Implement unified execution contracts
6. Implement file intelligence
7. Implement static analysis
8. Implement APK intelligence
9. Implement runtime diagnostics
10. Implement firmware intelligence
11. Implement binary comparison
12. Implement defensive security auditing
13. Implement diagnostic repair integration
14. Register CLI commands and skills
15. Integrate shared memory
16. Integrate existing NovaPhone and Combine interfaces
17. Implement security and resource controls
18. Install compatible free backends
19. Run real backend smoke tests
20. Run complete regression tests
21. Repair implementation-related failures
22. Refresh repository knowledge
23. Perform final source and security audit
24. Produce the completion report

---

## 8. Recovery Snapshot

Before any source modification, create a snapshot:
- `git add -- "docs/superpowers/specs/2026-12-22-nova-reverse-engine-design.md"` (this doc, by path)
- Record current test baseline (compile-only + run-battery counts)
- `git stash` is NOT used (per instructions: never-committed files are not ours to delete)

---

## 9. Testing Requirements

Real tests (not mocks alone) for:
- Tool discovery, capability registration
- File identification, APK analysis, binary analysis
- String extraction, binary comparison, firmware identification
- Structured output validation
- Backend failure handling, missing dependencies, invalid paths, malformed files
- Timeout enforcement, cancellation, memory limits, concurrent task prevention
- Secret redaction, prompt-injection resistance
- Unauthorized runtime attachment rejection
- Recovery and rollback
- Existing NovaPhone/Combine interface compatibility
- Pairing and ADB contract preservation

Benign test fixtures and locally compiled sample binaries only.

---

## 10. Repository Knowledge Refresh

After every source update/build:
```bash
bash tools/refresh-repository-knowledge.sh
```
Refresh Graphify indexes, searchable documentation, code catalogs. Inspect partial-extraction warnings. Do not modify generated files as a substitute for fixing original source.

---

## 11. Acceptance Criteria

- CLI discovers available analysis backends
- Installed backends execute real analysis
- Nova selects tools from natural-language requests
- Results contain verifiable evidence
- APK inspection and binary comparison work
- Native debugging works on supported platforms
- Unsupported tools reported accurately
- Cancellation and resource limits work
- Connection/pairing/ADB unchanged
- Owner workloads protected
- NovaPhone and Combine interfaces verified
- New tests pass, existing regressions reported accurately
- No secrets exposed
- No placeholders presented as complete

---

## 12. What I Need From You

1. **Approve this design** (or request changes) before I write any code.
2. **Confirm the test baseline** — I should run `bash tests/compile-only.sh` and `bash tests/run-battery.sh` on each repo before modifying anything.
3. **Confirm whether to install free backends** (Detect It Easy, FLOSS, Binwalk, Rizin, etc.) during implementation, or only implement the adapter code and report them as unavailable.

---

If this design looks right, say so and I'll proceed to the plan (invoke `writing-plans`) and then implementation.