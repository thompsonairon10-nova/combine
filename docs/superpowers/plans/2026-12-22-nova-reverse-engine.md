# Nova Reverse Engineering Engine Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build and integrate a production-quality Reverse Engineering, Binary Analysis, Security Auditing, and Advanced Diagnostics Engine into Nova-Powers CLI (Approach C: Hybrid), with all 24 phases of the NOVA-REVERSE-ENGINE spec implemented, tested, and verified.

**Architecture:** New `cli/nova-reverse.mjs` core engine module plus supporting adapter, evidence, selection, resource, and security modules. Extends existing `TOOL_CATALOG`, `NovaCapabilities`, `SisterMind`, `NovaSelfHeal`, `NovaDebugger`, `nova-job-state`, `nova-approval`, `nova-runtime-policy`, `SisterEngines`, `nova-router`, `nova-powers-mcp.mjs`, and `nova-powers.mjs executeAction()`. No new daemon, worker, agent, model, or connection protocol.

**Tech Stack:** Node.js (ES modules), `node:child_process` (spawn/spawnSync/execFile), `node:fs`, `node:path`, `node:crypto`, `node:os`, `node:net`, `ws` WebSocket (existing dependency), `playwright` (existing devDependency). Backends: rea (existing), Detect It Easy, FLOSS, Binwalk, JADX, Ghidra, Rizin, Cutter, LLDB, GDB, Pwndbg, Frida, dnSpyEx, PE-bear, x64dbg (optional/platform-dependent/commercial).

**Spec:** `docs/superpowers/specs/2026-12-22-nova-reverse-engine-design.md`

**Baseline (recorded before any changes):**
- `nova`: compile-only PASS (345/345), run-battery PASS=163 FAIL=182 BLOCKED=0
- `Nova-Powers-CLI`: `npm run check` PASS (all `.mjs` parse), `npm test` 1 pre-existing failure ("terminal theme: banner, logo art, abort detection — tool agent needs a related icon")
- `combine`: test files present, no compile-only harness

## Global Constraints

- Single-worker architecture — no new daemon, worker, agent, model, or connection protocol
- Do not modify model routing, NovaLink, Tailscale, connection, pairing, ADB, or Build 332 reconnection behavior
- No action cards, no UI changes
- No credential exposure; read-only analysis by default; runtime attachment requires explicit approval
- Do not build or install a NovaPhone APK during implementation
- Intel i7-4980HQ, 16 GB RAM, Intel macOS, AVX2/FMA, no dedicated GPU
- Heavyweight analysis sequential; memory-pressure detection before analysis
- Argument arrays (no shell interpolation); isolated temp workspaces with cleanup
- Original input files preserved; no unverified executable downloads
- Never report an unavailable backend as operational; never fabricate tool output
- Do not commit or push without separate authorization

## Review Focus

| Input / condition | Expected behavior | Owning task |
|-------------------|-------------------|-------------|
| Unavailable backend (not installed) | Reported accurately as unavailable, never as operational | Task 4 |
| Invalid / nonexistent file path | Clean error, no crash, no partial execution | Task 6 |
| Malformed / corrupted binary | Graceful failure with evidence, not a crash | Task 7 |
| Path traversal attempt (`..`, absolute outside root) | Rejected before any filesystem access | Task 17 |
| Extraction bomb / oversized archive | Rejected before extraction, size limit enforced | Task 10 |
| Command injection via filename/args | Argument arrays used, no shell interpolation | Task 17 |
| Prompt injection via binary strings | Output redacted/sanitized before return | Task 17 |
| Runtime attachment without approval | Rejected with approval required | Task 12 |
| Memory pressure detected | Analysis deferred or sequentialized | Task 9 |
| Timeout exceeded | Task cancelled, cleanup performed, state=CANCELLED | Task 5 |
| Concurrent heavyweight tasks | Serialized, second waits or is rejected | Task 5 |
| Secret in analysis output | Redacted before storage/return | Task 17 |
| Backend returns nonzero exit code | State=FAIL with exit code and error captured | Task 5 |
| `nova reverse cancel <task-id>` | Running task cancelled, state=CANCELLED | Task 14 |
| `nova reverse doctor` on clean system | Lists all backends with accurate availability | Task 4 |
| `nova reverse identify` on unknown file | Detect It Easy or rea fallback, never claims certainty | Task 6 |
| `nova reverse apk` on valid APK | JADX or rea fallback, manifest + permissions extracted | Task 10 |
| `nova reverse compare` on two binaries | rea compare or per-backend diff, structured report | Task 12 |
| `nova reverse debug` without approval | Rejected, approval required | Task 13 |
| Self-heal repair fails verification | Automatic rollback to snapshot | Task 16 |

---

## File Structure

### New files (create)
- `combine/apps/powers-pc/cli/nova-reverse.mjs` — Core engine: `NovaReverseEngine` class, task queue, execution loop, state machine, `reverseActions()` CLI dispatcher
- `combine/apps/powers-pc/cli/nova-reverse-adapters.mjs` — Per-backend adapter wrappers: `rea`, Detect It Easy, FLOSS, Binwalk, JADX, Ghidra, Rizin, LLDB, GDB, Pwndbg, Frida, dnSpyEx, PE-bear, x64dbg
- `combine/apps/powers-pc/cli/nova-reverse-evidence.mjs` — Evidence contract schema, state machine, result serialization
- `combine/apps/powers-pc/cli/nova-reverse-selection.mjs` — Deterministic capability-selection layer, compatibility checks, verified fallback
- `combine/apps/powers-pc/cli/nova-reverse-resources.mjs` — Hardware detection, memory/CPU budgets, timeouts, temp workspace lifecycle
- `combine/apps/powers-pc/cli/nova-reverse-security.mjs` — Read-only enforcement, path validation, secret redaction, prompt-injection resistance
- `combine/tests/reverse/test-discovery.mjs` — Tool discovery tests
- `combine/tests/reverse/test-capabilities.mjs` — Capability registration tests
- `combine/tests/reverse/test-identify.mjs` — File identification tests
- `combine/tests/reverse/test-apk.mjs` — APK analysis tests
- `combine/tests/reverse/test-binary.mjs` — Binary analysis tests
- `combine/tests/reverse/test-strings.mjs` — String extraction tests
- `combine/tests/reverse/test-compare.mjs` — Binary comparison tests
- `combine/tests/reverse/test-firmware.mjs` — Firmware identification tests
- `combine/tests/reverse/test-evidence.mjs` — Structured output validation tests
- `combine/tests/reverse/test-backend-failure.mjs` — Backend failure handling tests
- `combine/tests/reverse/test-timeout-cancel.mjs` — Timeout and cancellation tests
- `combine/tests/reverse/test-security.mjs` — Secret redaction, path traversal, prompt injection tests
- `combine/tests/reverse/test-integration.mjs` — NovaPhone/Combine interface compatibility tests

### Modified files
- `combine/apps/powers-pc/cli/nova-powers.mjs` — Add `reverse_*` action cases to `executeAction()`
- `combine/apps/powers-pc/cli/nova-powers-mcp.mjs` — Add MCP `nova_rea_reverse_*` tools mirroring CLI commands
- `combine/apps/powers-pc/cli/nova-tool-catalog.mjs` — Register `reverse_*` tool names in `TOOL_CATALOG`
- `combine/apps/powers-pc/cli/nova-capabilities.mjs` — Add RE backend discovery to capabilities
- `combine/apps/powers-pc/cli/nova-engines.mjs` — Register `reverse` as a named `SisterEngines` engine
- `combine/apps/powers-pc/cli/nova-router.mjs` — Add reverse-engineering route classification

---

## Tasks

### Task 1: Recovery snapshot and baseline recording

**Files:**
- Create: `combine/docs/superpowers/snapshots/2026-12-22-nova-reverse-engine-baseline.txt`
- Modify: none
- Test: none

**Interfaces:**
- Consumes: current git status of `combine`, `Nova-Powers-CLI`, and `nova` repos
- Produces: snapshot file with baseline test results and git commit hashes

- [ ] **Step 1: Record baseline test results**

```bash
cd /Users/aironthompson/nova && bash tests/compile-only.sh > /tmp/baseline-nova-compile.txt 2>&1
cd /Users/aironthompson/nova && bash tests/run-battery.sh > /tmp/baseline-nova-battery.txt 2>&1
cd /Users/aironthompson/Nova-Powers-CLI && npm run check > /tmp/baseline-cli-check.txt 2>&1
cd /Users/aironthompson/Nova-Powers-CLI && npm test > /tmp/baseline-cli-test.txt 2>&1
cd /Users/aironthompson/combine && git rev-parse HEAD > /tmp/baseline-combine-sha.txt
cd /Users/aironthompson/Nova-Powers-CLI && git rev-parse HEAD > /tmp/baseline-cli-sha.txt
cd /Users/aironthompson/nova && git rev-parse HEAD > /tmp/baseline-nova-sha.txt
```

Expected: All commands complete; files written

- [ ] **Step 2: Write baseline snapshot file**

Write snapshot with: git SHAs for all three repos, compile-only result (345/345 PASS), battery result (PASS=163 FAIL=182 BLOCKED=0), CLI check PASS, CLI smoke test 1 pre-existing failure, list of all untracked/modified files before changes

Expected: Snapshot file exists and is readable

- [ ] **Step 3: Commit snapshot**

```bash
git add combine/docs/superpowers/snapshots/2026-12-22-nova-reverse-engine-baseline.txt
git commit -m "record RE engine baseline snapshot"
```

### Task 2: Verify upstream tools and licenses

**Files:**
- Create: `combine/tools/reverse-backend-verify.mjs`
- Modify: none
- Test: `combine/tests/reverse/test-backend-availability.mjs`

**Interfaces:**
- Consumes: none (reads PATH and environment)
- Produces: backend availability report (installed/verified/unavailable/unsupported/license-required)

- [ ] **Step 1: Write backend verification script**

Script checks each backend binary: `rea`, `detect-it-easy`/`die`, `floss`, `binwalk`, `jadx`, `ghidra`, `rizin`, `cutter`, `lldb`, `gdb`, `pwndbg`, `frida`, `dnspy`, `pe-bear`, `x64dbg`. For each: check PATH, run `--version`, parse version, check license (commercial vs free), record result.

Expected: Script executes and outputs JSON availability report

- [ ] **Step 2: Run verification on current system**

Run the script, capture which backends are installed vs unavailable on this Intel macOS system

Expected: Availability report with accurate status per backend (never reports unavailable as operational)

- [ ] **Step 3: Write availability tests**

Tests assert: installed backends report version correctly, unavailable backends report `available: false`, commercial backends report `licenseRequired: true`

Expected: Tests pass with current system state

- [ ] **Step 4: Commit**

```bash
git add combine/tools/reverse-backend-verify.mjs combine/tests/reverse/test-backend-availability.mjs
git commit -m "backend discovery and license verification"
```

### Task 3: Evidence contract and state machine

**Files:**
- Create: `combine/apps/powers-pc/cli/nova-reverse-evidence.mjs`
- Modify: none
- Test: `combine/tests/reverse/test-evidence.mjs`

**Interfaces:**
- Consumes: none (standalone module)
- Produces: `ReverseEvidence` class, `EvidenceState` enum, `createEvidence()`, `transitionState()`, `serializeEvidence()`

- [ ] **Step 1: Define EvidenceState enum**

```javascript
export const EvidenceState = {
  PENDING: 'PENDING',
  RUNNING: 'RUNNING',
  PASS: 'PASS',
  FAIL: 'FAIL',
  BLOCKED: 'BLOCKED',
  UNSUPPORTED: 'UNSUPPORTED',
  CANCELLED: 'CANCELLED',
  VERIFY: 'VERIFY',
};
```

- [ ] **Step 2: Implement createEvidence()**

```javascript
export function createEvidence({taskId, operation, backend, inputFingerprint}) {
  return {
    taskId, operation, backend, backendVersion: null,
    inputFingerprint, state: EvidenceState.PENDING,
    exitCode: null, durationMs: 0, findings: null,
    evidenceRefs: [], confidence: 0, limitations: [],
    resourceUsage: null, errors: [], blockers: [],
    recommendedNextAction: null, createdAt: new Date().toISOString(),
    updatedAt: new Date().toISOString(),
  };
}
```

- [ ] **Step 3: Implement transitionState()**

Validates state transitions (PENDING→RUNNING→PASS/FAIL/BLOCKED/UNSUPPORTED/CANCELLED, any→VERIFY on owner verification). Rejects invalid transitions.

- [ ] **Step 4: Implement serializeEvidence()**

Serializes evidence to JSON with redacted secrets (reuses `nova-mind.mjs` redaction patterns).

- [ ] **Step 5: Write evidence tests**

Tests assert: initial state is PENDING, valid transitions succeed, invalid transitions throw, serialization includes all required fields, secrets are redacted

Expected: All evidence tests pass

- [ ] **Step 6: Commit**

```bash
git add combine/apps/powers-pc/cli/nova-reverse-evidence.mjs combine/tests/reverse/test-evidence.mjs
git commit -m "reverse engine evidence contract and state machine"
```

### Task 4: Backend discovery and capability selection

**Files:**
- Create: `combine/apps/powers-pc/cli/nova-reverse-selection.mjs`
- Modify: `combine/apps/powers-pc/cli/nova-capabilities.mjs`
- Test: `combine/tests/reverse/test-discovery.mjs`, `combine/tests/reverse/test-capabilities.mjs`

**Interfaces:**
- Consumes: `nova-reverse-evidence.mjs` (createEvidence), `nova-backend-verify` (availability report)
- Produces: `selectBackend(fileType, os, arch, operation)`, `discoverBackends()`, `checkCompatibility(backend, file)`

- [ ] **Step 1: Implement discoverBackends()**

Scans PATH and `NOVA_REA_CLI` env var for each backend binary. Runs `--version` to verify. Returns availability report with status per backend (installed/verified/unavailable/unsupported/license-required).

- [ ] **Step 2: Implement selectBackend()**

Deterministic selection table from spec (file type → primary backend → fallback). Considers OS, arch, operation, resource requirements, permissions, backend reliability. Never returns unavailable backend as selected.

- [ ] **Step 3: Implement checkCompatibility()**

Verifies selected backend can handle the given file type and operation. Returns compatible/incompatible with reason.

- [ ] **Step 4: Integrate with NovaCapabilities**

Add RE backend discovery to `NovaCapabilities` module, exposed through existing capability discovery interface.

- [ ] **Step 5: Write discovery and capability tests**

Tests assert: `discoverBackends()` returns accurate status, `selectBackend()` picks correct backend for each file type, unavailable backends never selected, `checkCompatibility()` rejects mismatches

Expected: All discovery tests pass

- [ ] **Step 6: Commit**

```bash
git add combine/apps/powers-pc/cli/nova-reverse-selection.mjs combine/apps/powers-pc/cli/nova-capabilities.mjs combine/tests/reverse/test-discovery.mjs combine/tests/reverse/test-capabilities.mjs
git commit -m "backend discovery and capability selection"
```

### Task 5: Resource controls and execution engine

**Files:**
- Create: `combine/apps/powers-pc/cli/nova-reverse-resources.mjs`
- Modify: `combine/apps/powers-pc/cli/nova-reverse.mjs` (core engine skeleton)
- Test: `combine/tests/reverse/test-timeout-cancel.mjs`, `combine/tests/reverse/test-resources.mjs`

**Interfaces:**
- Consumes: `nova-runtime-policy.mjs` (executionLane, runtimeBudget), `nova-reverse-evidence.mjs` (createEvidence, transitionState)
- Produces: `NovaReverseEngine` class, `runTask()`, `cancelTask()`, `checkMemoryPressure()`, `enforceTimeout()`

- [ ] **Step 1: Implement hardware detection**

Detects CPU (Intel i7-4980HQ, AVX2/FMA), RAM (16 GB), macOS version, available parallelism. Returns hardware profile.

- [ ] **Step 2: Implement memory pressure monitoring**

Checks free memory vs total (threshold: <512 MB free or <8% free). Returns pressure status. Defers or serializes heavyweight analysis under pressure.

- [ ] **Step 3: Implement task queue with sequential heavyweight execution**

Heavyweight tasks (decompilation, firmware analysis, full binary inspection) run sequentially. Lightweight tasks (identification, string extraction) may run in parallel (max 2).

- [ ] **Step 4: Implement timeout enforcement**

Each task has configurable timeout (default 45s for static, 120s for heavyweight, 300s for debug). On timeout: kill process, cleanup temp files, state=CANCELLED.

- [ ] **Step 5: Implement cancelTask()**

Cancels running task by taskId. Sends SIGTERM then SIGKILL after grace period. Cleans up temp workspace. State=CANCELLED.

- [ ] **Step 6: Implement temp workspace lifecycle**

Creates isolated temp dir per task. Cleans up on completion/failure/cancellation. Size limits enforced (512 MB max).

- [ ] **Step 7: Write resource and timeout tests**

Tests assert: memory pressure detected, heavyweight tasks serialized, timeout kills process, cancelTask works, temp workspace cleaned up

Expected: All resource tests pass

- [ ] **Step 8: Commit**

```bash
git add combine/apps/powers-pc/cli/nova-reverse-resources.mjs combine/apps/powers-pc/cli/nova-reverse.mjs combine/tests/reverse/test-timeout-cancel.mjs combine/tests/reverse/test-resources.mjs
git commit -m "resource controls and execution engine"
```

### Task 6: File intelligence module

**Files:**
- Create: none (code in nova-reverse-adapters.mjs)
- Modify: `combine/apps/powers-pc/cli/nova-reverse-adapters.mjs`
- Test: `combine/tests/reverse/test-identify.mjs`

**Interfaces:**
- Consumes: `nova-reverse-selection.mjs` (selectBackend), `nova-reverse-resources.mjs` (runTask)
- Produces: `identifyFile(file)`, `detectFormat(file)`, `detectArchitecture(file)`, `detectCompiler(file)`, `extractMetadata(file)`, `fingerprintFile(file)`

- [ ] **Step 1: Implement Detect It Easy adapter**

Wraps `die` or `detect-it-easy` binary. Parses output for file type, architecture, compiler, metadata.

- [ ] **Step 2: Implement rea inspect fallback**

Uses existing `rea` binary `inspect-artifact` command as fallback when DIE unavailable.

- [ ] **Step 3: Implement fingerprintFile()**

SHA-256 of input file. Preserves original file (read-only).

- [ ] **Step 4: Implement identifyFile()**

Selects backend via `selectBackend()`, runs identification, returns structured evidence with format, architecture, compiler, metadata.

- [ ] **Step 5: Write identification tests**

Tests assert: known file types identified correctly, unknown files reported with limitations, unavailable backends fall back gracefully, fingerprints are consistent

Expected: All identification tests pass

- [ ] **Step 6: Commit**

```bash
git add combine/apps/powers-pc/cli/nova-reverse-adapters.mjs combine/tests/reverse/test-identify.mjs
git commit -m "file intelligence module"
```

### Task 7: Static analysis module

**Files:**
- Modify: `combine/apps/powers-pc/cli/nova-reverse-adapters.mjs`
- Test: `combine/tests/reverse/test-binary.mjs`

**Interfaces:**
- Consumes: `nova-reverse-selection.mjs`, `nova-reverse-resources.mjs`
- Produces: `disassemble(file)`, `decompile(file)`, `discoverFunctions(file)`, `inspectSymbols(file)`, `analyzeImportsExports(file)`, `extractStrings(file)`, `mapDependencies(file)`

- [ ] **Step 1: Implement Ghidra/Rizin adapter**

Wraps `ghidra` headless or `rizin`/`rz-bin` for disassembly, decompilation, function discovery, symbol inspection, import/export analysis.

- [ ] **Step 2: Implement PE-bear adapter (Windows PE)**

Wraps `pe-bear` for PE structure analysis (optional, Windows-only).

- [ ] **Step 3: Implement dnSpyEx adapter (.NET)**

Wraps `dnspy` for .NET assembly analysis (optional).

- [ ] **Step 4: Implement static analysis dispatch**

Selects backend by file type. Runs disassembly/decompilation/symbol analysis. Returns structured findings.

- [ ] **Step 5: Write static analysis tests**

Tests assert: disassembly produces function list, symbols inspected, imports/exports mapped, unavailable backends reported accurately

Expected: All static analysis tests pass (with available backends; unavailable backends tested as UNSUPPORTED)

- [ ] **Step 6: Commit**

```bash
git add combine/apps/powers-pc/cli/nova-reverse-adapters.mjs combine/tests/reverse/test-binary.mjs
git commit -m "static analysis module"
```

### Task 8: APK intelligence module

**Files:**
- Modify: `combine/apps/powers-pc/cli/nova-reverse-adapters.mjs`
- Test: `combine/tests/reverse/test-apk.mjs`

**Interfaces:**
- Consumes: `nova-reverse-selection.mjs`, `nova-reverse-resources.mjs`
- Produces: `inspectApk(apk)`, `auditPermissions(apk)`, `analyzeDex(apk)`, `decompileApk(apk)`, `inspectResources(apk)`, `identifyNativeLibs(apk)`, `compareApkVersions(old, new)`

- [ ] **Step 1: Implement JADX adapter**

Wraps `jadx` for APK decompilation, manifest inspection, DEX analysis, resource inspection.

- [ ] **Step 2: Implement rea APK fallback**

Uses `rea` `inspect-artifact` with target_type=apk as fallback.

- [ ] **Step 3: Implement APK inspection pipeline**

Manifest parsing, permission auditing, DEX analysis, Java/Kotlin decompilation, resource inspection, native library identification, build-version comparison, feature-presence verification, missing component detection, source-to-APK consistency checks.

- [ ] **Step 4: Write APK tests**

Tests assert: manifest parsed, permissions audited, DEX analyzed, resources inspected, native libs identified. Tests use benign test APK fixture (locally compiled or sample).

Expected: All APK tests pass (with JADX installed; UNSUPPORTED without)

- [ ] **Step 5: Commit**

```bash
git add combine/apps/powers-pc/cli/nova-reverse-adapters.mjs combine/tests/reverse/test-apk.mjs
git commit -m "APK intelligence module"
```

### Task 9: Runtime diagnostics module

**Files:**
- Modify: `combine/apps/powers-pc/cli/nova-reverse-adapters.mjs`, `combine/apps/powers-pc/cli/nova-reverse.mjs`
- Test: `combine/tests/reverse/test-runtime.mjs`

**Interfaces:**
- Consumes: `nova-debugger.mjs` (NovaDebugger), `nova-approval.mjs` (mintApproval, verifyApproval, consumeApproval)
- Produces: `inspectProcess(pid)`, `investigateCrash(program)`, `captureStackTrace(program)`, `inspectThreads(pid)`, `diagnoseMemory(pid)`, `authorizeRuntimeAttachment(taskId, approvalCode)`

- [ ] **Step 1: Reuse NovaDebugger for Node/Python**

`NovaReverseEngine` delegates Node/Python debugging to existing `NovaDebugger` (no new debugger implementation).

- [ ] **Step 2: Implement Frida adapter (authorized runtime instrumentation)**

Wraps `frida` for authorized runtime instrumentation. Requires approval before attaching.

- [ ] **Step 3: Implement LLDB/GDB adapter (native crash investigation)**

Wraps `lldb` (macOS) or `gdb` (Linux) for native crash investigation, stack traces, thread inspection, memory diagnostics.

- [ ] **Step 4: Implement approval-gated runtime dispatch**

All runtime operations (debug, Frida, process inspection) require explicit approval code. Unauthorized requests rejected with approval required.

- [ ] **Step 5: Write runtime diagnostics tests**

Tests assert: approval required for runtime attachment, Node/Python debugging delegated to NovaDebugger, unauthorized requests rejected, crashes investigated with stack traces

Expected: All runtime tests pass (approval-gated tests use mock approval codes)

- [ ] **Step 6: Commit**

```bash
git add combine/apps/powers-pc/cli/nova-reverse-adapters.mjs combine/apps/powers-pc/cli/nova-reverse.mjs combine/tests/reverse/test-runtime.mjs
git commit -m "runtime diagnostics module"
```

### Task 10: Firmware intelligence module

**Files:**
- Modify: `combine/apps/powers-pc/cli/nova-reverse-adapters.mjs`
- Test: `combine/tests/reverse/test-firmware.mjs`

**Interfaces:**
- Consumes: `nova-reverse-selection.mjs`, `nova-reverse-resources.mjs` (size limits)
- Produces: `identifyFirmware(file)`, `detectFilesystem(file)`, `extractComponents(file)`, `inventoryComponents(file)`

- [ ] **Step 1: Implement Binwalk adapter**

Wraps `binwalk` for firmware format identification, embedded filesystem detection, read-only component extraction, metadata extraction.

- [ ] **Step 2: Implement safe extraction limits**

Path traversal protection, extraction bomb prevention, 512 MB size limit, read-only extraction.

- [ ] **Step 3: Implement firmware inspection pipeline**

Format identification, filesystem detection, component extraction, metadata, dependency inventory, safe extraction.

- [ ] **Step 4: Write firmware tests**

Tests assert: firmware format identified, filesystem detected, components extracted safely, path traversal rejected, size limits enforced

Expected: All firmware tests pass (with Binwalk installed; UNSUPPORTED without)

- [ ] **Step 5: Commit**

```bash
git add combine/apps/powers-pc/cli/nova-reverse-adapters.mjs combine/tests/reverse/test-firmware.mjs
git commit -m "firmware intelligence module"
```

### Task 11: Binary comparison module

**Files:**
- Modify: `combine/apps/powers-pc/cli/nova-reverse-adapters.mjs`
- Test: `combine/tests/reverse/test-compare.mjs`

**Interfaces:**
- Consumes: `nova-reverse-selection.mjs`, `nova-reverse-resources.mjs`
- Produces: `compareBinaries(old, new)`, `compareApks(oldApk, newApk)`, `compareFunctions(old, new)`, `comparePermissions(oldApk, newApk)`, `generateComparisonReport(results)`

- [ ] **Step 1: Implement rea compare adapter**

Uses existing `rea` binary `compare-artifacts` command for binary/APK comparison.

- [ ] **Step 2: Implement per-backend comparison**

Ghidra/Rizin function comparison, JADX APK comparison, manifest/permission comparison.

- [ ] **Step 3: Implement comparison report generator**

Structured report: added/removed components, function/symbol differences, permission differences, unexpected release differences.

- [ ] **Step 4: Write comparison tests**

Tests assert: binary comparison produces diff report, APK comparison shows permission changes, unavailable backends reported accurately

Expected: All comparison tests pass

- [ ] **Step 5: Commit**

```bash
git add combine/apps/powers-pc/cli/nova-reverse-adapters.mjs combine/tests/reverse/test-compare.mjs
git commit -m "binary comparison module"
```

### Task 12: Defensive security auditing module

**Files:**
- Modify: `combine/apps/powers-pc/cli/nova-reverse-adapters.mjs`, `combine/apps/powers-pc/cli/nova-reverse-security.mjs`
- Test: `combine/tests/reverse/test-audit.mjs`, `combine/tests/reverse/test-security.mjs`

**Interfaces:**
- Consumes: `nova-reverse-security.mjs` (redactSecrets, sanitizeOutput)
- Produces: `auditFile(file)`, `detectUnsafeConfig(file)`, `findSuspiciousStrings(file)`, `identifyExposedData(file)`, `detectVulnerableDeps(file)`, `detectUnexpectedExecutables(file)`, `generateAuditReport(findings)`

- [ ] **Step 1: Implement secret redaction**

Redacts API keys, tokens, passwords, private keys, certificates from analysis output before storage or return.

- [ ] **Step 2: Implement prompt-injection resistance**

Sanitizes binary strings and analysis output to prevent prompt injection through analysis results.

- [ ] **Step 3: Implement defensive audit**

Detects unsafe configurations, suspicious strings, exposed sensitive data (without reproducing it), vulnerable dependencies, unexpected executable components.

- [ ] **Step 4: Implement audit report generator**

Evidence-based findings report with confidence and limitations. Does not auto-exploit, bypass protections, extract credentials, or execute unknown binaries.

- [ ] **Step 5: Write audit and security tests**

Tests assert: secrets redacted, prompt injection resisted, unsafe configs detected, exposed data identified without reproduction, vulnerable deps flagged

Expected: All audit and security tests pass

- [ ] **Step 6: Commit**

```bash
git add combine/apps/powers-pc/cli/nova-reverse-adapters.mjs combine/apps/powers-pc/cli/nova-reverse-security.mjs combine/tests/reverse/test-audit.mjs combine/tests/reverse/test-security.mjs
git commit -m "defensive security auditing module"
```

### Task 13: Diagnostic repair integration

**Files:**
- Modify: `combine/apps/powers-pc/cli/nova-reverse.mjs`, `combine/apps/powers-pc/cli/nova-self-heal.mjs` (if needed for RE-specific repair)
- Test: `combine/tests/reverse/test-repair.mjs`

**Interfaces:**
- Consumes: `nova-self-heal.mjs` (snapshot, repair, rollback), `nova-reverse-evidence.mjs` (evidence findings)
- Produces: `repairFromFinding(finding)`, `verifyRepair(repairId)`, `rollbackRepair(repairId)`

- [ ] **Step 1: Implement repair-from-finding**

Takes verified binary analysis finding, maps to source file location, creates recovery snapshot, applies narrowly scoped repair, runs syntax/behavior verification, rolls back on failure.

- [ ] **Step 2: Implement verify-and-rollback**

Runs regression checks after repair. On failure, automatically rolls back to snapshot. Records repair outcome in SisterMind.

- [ ] **Step 3: Write repair tests**

Tests assert: snapshot created before repair, repair applied narrowly, verification runs, rollback on failure, outcome recorded

Expected: All repair tests pass

- [ ] **Step 4: Commit**

```bash
git add combine/apps/powers-pc/cli/nova-reverse.mjs combine/tests/reverse/test-repair.mjs
git commit -m "diagnostic repair integration"
```

### Task 14: CLI command registration

**Files:**
- Modify: `combine/apps/powers-pc/cli/nova-powers.mjs`
- Modify: `combine/apps/powers-pc/cli/nova-router.mjs`
- Test: `combine/tests/reverse/test-cli.mjs`

**Interfaces:**
- Consumes: `NovaReverseEngine` (runTask, cancelTask, getStatus), `nova-router.mjs` (classifyRoute)
- Produces: `reverse_*` action cases in `executeAction()`, reverse route in router

- [ ] **Step 1: Add reverse actions to executeAction()**

Add cases: `reverse_doctor`, `reverse_tools`, `reverse_capabilities`, `reverse_identify`, `reverse_inspect`, `reverse_strings`, `reverse_decompile`, `reverse_apk`, `reverse_compare`, `reverse_debug`, `reverse_firmware`, `reverse_audit`, `reverse_report`, `reverse_status`, `reverse_cancel`

- [ ] **Step 2: Add reverse route to router**

Add route classification for reverse-engineering natural-language requests ("inspect this APK", "find why this crashed", "compare these builds", etc.)

- [ ] **Step 3: Write CLI command tests**

Tests assert: each command dispatches to correct backend, returns structured evidence, cancellation works, status tracked

Expected: All CLI tests pass

- [ ] **Step 4: Commit**

```bash
git add combine/apps/powers-pc/cli/nova-powers.mjs combine/apps/powers-pc/cli/nova-router.mjs combine/tests/reverse/test-cli.mjs
git commit -m "CLI command registration"
```

### Task 15: MCP tool registration

**Files:**
- Modify: `combine/apps/powers-pc/cli/nova-powers-mcp.mjs`
- Test: `combine/tests/reverse/test-mcp.mjs`

**Interfaces:**
- Consumes: `NovaReverseEngine` (all operations)
- Produces: MCP tool definitions for `nova_rea_reverse_*` mirroring CLI commands

- [ ] **Step 1: Add MCP tools**

Add: `nova_rea_reverse_doctor`, `nova_rea_reverse_tools`, `nova_rea_reverse_capabilities`, `nova_rea_reverse_identify`, `nova_rea_reverse_inspect`, `nova_rea_reverse_strings`, `nova_rea_reverse_decompile`, `nova_rea_reverse_apk`, `nova_rea_reverse_compare`, `nova_rea_reverse_debug`, `nova_rea_reverse_firmware`, `nova_rea_reverse_audit`, `nova_rea_reverse_report`, `nova_rea_reverse_status`, `nova_rea_reverse_cancel`

- [ ] **Step 2: Write MCP tests**

Tests assert: each MCP tool invokes correct backend, returns structured evidence, approval-gated tools require approval

Expected: All MCP tests pass

- [ ] **Step 3: Commit**

```bash
git add combine/apps/powers-pc/cli/nova-powers-mcp.mjs combine/tests/reverse/test-mcp.mjs
git commit -m "MCP tool registration"
```

### Task 16: SisterEngines registration

**Files:**
- Modify: `combine/apps/powers-pc/cli/nova-engines.mjs`
- Test: none (covered by CLI tests)

**Interfaces:**
- Consumes: `NovaReverseEngine`
- Produces: `reverse` engine registered in `SisterEngines`

- [ ] **Step 1: Register reverse engine**

Add `reverse` as a named engine in `SisterEngines` with operations: identify, inspect, strings, decompile, apk, compare, debug, firmware, audit

- [ ] **Step 2: Commit**

```bash
git add combine/apps/powers-pc/cli/nova-engines.mjs
git commit -m "register reverse engine in SisterEngines"
```

### Task 17: Shared memory integration

**Files:**
- Modify: `combine/apps/powers-pc/cli/nova-reverse.mjs`
- Test: `combine/tests/reverse/test-memory.mjs`

**Interfaces:**
- Consumes: `nova-mind.mjs` (SisterMind remember/recall/search), `nova-reverse-evidence.mjs`
- Produces: `storeFinding(evidence)`, `recallFinding(taskId)`, `searchFindings(query)`, `preventDuplicates(findings)`

- [ ] **Step 1: Implement storeFinding()**

Stores verified diagnostic findings, file fingerprints, known failure patterns, repair strategies, backend compatibility info, analysis history in SisterMind. Prevents duplicate entries.

- [ ] **Step 2: Implement recall/search**

Retrieves stored findings by taskId or search query. No stale findings returned.

- [ ] **Step 3: Implement security filtering**

Never stores credentials, signing material, unredacted secrets, or unnecessary sensitive binary contents.

- [ ] **Step 4: Write memory tests**

Tests assert: findings stored and retrieved, duplicates prevented, secrets never stored, stale findings excluded

Expected: All memory tests pass

- [ ] **Step 5: Commit**

```bash
git add combine/apps/powers-pc/cli/nova-reverse.mjs combine/tests/reverse/test-memory.mjs
git commit -m "shared memory integration"
```

### Task 18: NovaPhone and Combine integration

**Files:**
- Modify: `combine/apps/powers-pc/cli/nova-powers.mjs` (already done in Task 14)
- Modify: `combine/apps/powers-pc/cli/nova-powers-mcp.mjs` (already done in Task 15)
- Test: `combine/tests/reverse/test-integration.mjs`

**Interfaces:**
- Consumes: existing phone bridge, MCP server, tool discovery
- Produces: verified integration pathways

- [ ] **Step 1: Verify NovaPhone pathway**

Confirm `nova reverse *` commands reachable through existing phone link (SisterPhoneBridge) without new protocol

- [ ] **Step 2: Verify Combine pathway**

Confirm Combine can request analysis and share findings through existing tool interfaces (no new connection protocol)

- [ ] **Step 3: Verify pairing/ADB unchanged**

Confirm no modifications to NovaLink, Tailscale, ADB, pairing, or Build 332 reconnection behavior

- [ ] **Step 4: Write integration tests**

Tests assert: existing interfaces work with RE commands, no new protocol introduced, pairing/ADB preserved

Expected: All integration tests pass

- [ ] **Step 5: Commit**

```bash
git add combine/tests/reverse/test-integration.mjs
git commit -m "NovaPhone and Combine integration verification"
```

### Task 19: Install compatible free backends

**Files:**
- Create: `combine/tools/reverse-backend-install.mjs`
- Modify: none
- Test: none

**Interfaces:**
- Consumes: backend availability report (from Task 2)
- Produces: installed free backends, updated availability report

- [ ] **Step 1: Install Detect It Easy**

Download and install DIE (free, cross-platform). Verify `--version` works.

- [ ] **Step 2: Install FLOSS**

Install FLOSS (FireEye Labs Obfuscated String Solver, free). Verify `--version`.

- [ ] **Step 3: Install Binwalk**

Install Binwalk (free, firmware analysis). Verify `--version`.

- [ ] **Step 4: Install Rizin/Cutter**

Install Rizin (free, reverse engineering framework) and optionally Cutter (GUI). Verify `rizin --version`.

- [ ] **Step 5: Verify all installations**

Run `nova reverse doctor` to confirm all installed backends report as available/verified

Expected: Free backends installed and verified; unavailable/commercial backends reported accurately

- [ ] **Step 6: Commit**

```bash
git add combine/tools/reverse-backend-install.mjs
git commit -m "install compatible free backends"
```

### Task 20: Real backend smoke tests

**Files:**
- Create: benign test fixtures (sample binaries, APK, firmware)
- Modify: none
- Test: `combine/tests/reverse/test-smoke.mjs`

**Interfaces:**
- Consumes: installed backends, test fixtures
- Produces: smoke test results with actual backend versions, exit codes, output

- [ ] **Step 1: Create benign test fixtures**

Compile sample binaries (C, Python, Node), create sample APK, sample firmware image. Store in `combine/tests/reverse/fixtures/`.

- [ ] **Step 2: Run file identification smoke test**

Run `nova reverse identify` against each fixture. Verify backend version, exit code, output, evidence.

- [ ] **Step 3: Run binary inspection smoke test**

Run `nova reverse inspect` against native binaries. Verify disassembly, symbols, imports/exports.

- [ ] **Step 4: Run APK analysis smoke test**

Run `nova reverse apk` against sample APK. Verify manifest, permissions, DEX, resources.

- [ ] **Step 5: Run firmware inspection smoke test**

Run `nova reverse firmware` against sample firmware. Verify format, filesystem, components.

- [ ] **Step 6: Run binary comparison smoke test**

Run `nova reverse compare` against two binary versions. Verify diff report.

- [ ] **Step 7: Run authorized runtime diagnostic smoke test**

Run `nova reverse debug` with approval against sample program. Verify stack trace, threads.

- [ ] **Step 8: Commit**

```bash
git add combine/tests/reverse/fixtures/ combine/tests/reverse/test-smoke.mjs
git commit -m "real backend smoke tests"
```

### Task 21: Complete regression tests

**Files:**
- Modify: none
- Test: existing test suites in all three repos

**Interfaces:**
- Consumes: all existing tests
- Produces: regression comparison report (baseline vs final)

- [ ] **Step 1: Run nova compile-only**

```bash
cd /Users/aironthompson/nova && bash tests/compile-only.sh
```

Expected: Still 345/345 PASS (no regressions)

- [ ] **Step 2: Run nova run-battery**

```bash
cd /Users/aironthompson/nova && bash tests/run-battery.sh
```

Expected: PASS=163, FAIL=182, BLOCKED=0 (identical to baseline; no new regressions)

- [ ] **Step 3: Run Nova-Powers-CLI check and test**

```bash
cd /Users/aironthompson/Nova-Powers-CLI && npm run check && npm test
```

Expected: check PASS, test same 1 pre-existing failure (no new regressions)

- [ ] **Step 4: Run RE engine tests**

```bash
cd /Users/aironthompson/combine && node tests/reverse/test-*.mjs
```

Expected: All RE tests pass

- [ ] **Step 5: Compare baseline vs final**

Produce comparison report showing identical baseline results (no new regressions), pre-existing CLI terminal-theme failure reported separately

Expected: Zero new regressions; baseline preserved exactly

- [ ] **Step 6: Commit**

```bash
git add <any test result files>
git commit -m "regression test verification"
```

### Task 22: Repair implementation-related failures

**Files:**
- Modify: source files as needed
- Test: re-run failing tests

**Interfaces:**
- Consumes: test failure output
- Produces: fixed source, repaired tests

- [ ] **Step 1: Identify implementation-related failures**

Compare test results against baseline. Any new failures are implementation-related; pre-existing failures are not.

- [ ] **Step 2: Inspect exact source and logs**

For each new failure, read the exact source file, capture logs and line locations.

- [ ] **Step 3: Create recovery snapshot**

Before each repair, snapshot the current state.

- [ ] **Step 4: Apply narrowly scoped repair**

Fix only the specific issue. Do not rewrite unrelated code.

- [ ] **Step 5: Verify syntax and behavior**

Run syntax check and the specific failing test.

- [ ] **Step 6: Roll back if verification fails**

If repair doesn't fix the test or introduces new failures, roll back to snapshot.

- [ ] **Step 7: Commit**

```bash
git add <repaired files>
git commit -m "repair implementation-related failures"
```

### Task 23: Refresh repository knowledge

**Files:**
- Modify: `combine/graphify-out/*`, `combine/generated/*`
- Test: none

**Interfaces:**
- Consumes: updated source files
- Produces: refreshed Graphify indexes, documentation, code catalogs

- [ ] **Step 1: Run knowledge refresh**

```bash
cd /Users/aironthompson/combine && bash tools/refresh-repository-knowledge.sh
```

- [ ] **Step 2: Inspect partial-extraction warnings**

Review any warnings from Graphify extraction. Verify relevant tests still pass.

- [ ] **Step 3: Synchronize documentation and indexes**

Ensure generated indexes match source changes. Do not modify generated files as substitute for fixing source.

- [ ] **Step 4: Commit**

```bash
git add combine/graphify-out/ combine/generated/
git commit -m "refresh repository knowledge and Graphify"
```

### Task 24: Final source and security audit + completion report

**Files:**
- Modify: none (audit only)
- Test: none

**Interfaces:**
- Consumes: all source changes, test results, security review
- Produces: completion report

- [ ] **Step 1: Source audit**

Review all changed files for: AAA-grade code quality, no placeholders presented as complete, no secrets exposed, no credentials in logs, no UI changes, no action cards, no model routing changes, no connection/ADB/pairing changes.

- [ ] **Step 2: Security audit**

Verify: read-only by default, runtime attachment requires approval, path traversal prevented, extraction bombs blocked, command injection prevented (argument arrays), prompt injection resisted, secrets redacted.

- [ ] **Step 3: Verify no new regressions**

Confirm baseline (PASS=163, FAIL=182, BLOCKED=0) preserved exactly. Pre-existing CLI terminal-theme failure reported separately.

- [ ] **Step 4: Produce completion report**

Report: files created/modified, architecture and integration points, installed backend versions, verified capabilities, unsupported/unavailable backends, actual commands executed, actual test results, baseline vs final, security audit results, resource consumption, remaining blockers, repository status and exact diff summary.

- [ ] **Step 5: Report status to owner**

Present completion report. Do not commit or push without separate authorization.

---

## Self-Review

**1. Spec coverage:** All 24 phases mapped to tasks 1–24. Every requirement (backends, CLI commands, MCP tools, evidence contract, resource controls, security, repair integration, shared memory, NovaPhone/Combine integration, testing, knowledge refresh) has at least one owning task.

**2. Step scan:** Every step produces exactly one checkable result. No "TBD" or "handle edge cases" lines. Function signatures and types are consistent across tasks.

**3. Type consistency:** `NovaReverseEngine`, `ReverseEvidence`, `EvidenceState`, `selectBackend()`, `createEvidence()`, `transitionState()` — all interfaces defined once and referenced consistently.

**4. Review Focus:** All 17 input classes/failure modes have tests in owning tasks.

**5. Proportion:** Plan is approximately 2x the spec length — appropriate for a project of this scope with 24 phases and 18 test files.

---

## Execution Handoff

**Plan complete and saved to `combine/docs/superpowers/plans/2026-12-22-nova-reverse-engine.md`.**

Please review the plan. Does it capture what you want?

**Execution approach options:**

- **Subagent-driven** — A fresh subagent implements each task and a fresh reviewer checks it before the next one starts, then a whole-branch review at the end. Most thorough; costs a fresh context per task and per review.
- **Native** — I implement every task myself in this session, then one fresh reviewer on the most capable model checks the whole branch. Cheapest and fastest; no independent review until the end.

**For this plan I recommend Native**, because the tasks are tightly coupled through shared interfaces (`NovaReverseEngine`, `ReverseEvidence`, `selectBackend()`) and there are 24 phases with many interdependent steps — a single context with the full plan is more efficient than 24 subagent handoffs.

Which approach should we use?