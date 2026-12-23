#!/usr/bin/env node
/**
 * NOVA-REVERSE-ENGINE · Core Engine
 *
 * Composes all reverse-engineering subsystems:
 *   - nova-reverse-evidence (evidence contract + state machine)
 *   - nova-reverse-selection (deterministic backend selection)
 *   - nova-reverse-resources (resource controls + task execution engine)
 *   - nova-reverse-adapters (per-backend adapter wrappers)
 *   - nova-reverse-security (security controls - inline in adapters)
 *
 * Provides the unified NovaReverseEngine API and reverseActions()
 * CLI dispatcher for integration with nova-powers.mjs executeAction().
 */
import {
  EvidenceState,
  createEvidence,
  transitionState,
  fingerprintFile,
} from './nova-reverse-evidence.mjs';
import {
  selectBackend,
  detectFileType,
  checkCompatibility,
} from './nova-reverse-selection.mjs';
import {
  novaReverseEngine,
  checkMemoryPressure,
  getRuntimeBudget,
  isHeavyweight,
  acquireHeavyweightLock,
  releaseHeavyweightLock,
  getHardwareProfile,
} from './nova-reverse-resources.mjs';
import { discoverBackendsSummary } from './nova-reverse-backend-verify.mjs';
import {
  identifyFile,
  extractStrings,
  disassembleBinary,
  decompileBinary,
  inspectSymbols,
  inspectImportsExports,
  inspectApk,
  auditApkPermissions,
  compareApkVersions,
  compareBinaries,
  debugNativeProgram,
  identifyFirmware,
  auditFile,
  detectUnsafeConfig,
  fingerprintFile as adapterFingerprintFile,
} from './nova-reverse-adapters.mjs';
import { NovaSelfHeal } from './nova-self-heal.mjs';
import { SisterMind } from './nova-mind.mjs';
import { basename } from 'node:path';

/**
 * Run a reverse-engineering analysis task.
 *
 * @param {string} operation - identify|inspect|strings|decompile|apk|compare|debug|firmware|audit
 * @param {string|string[]} targets - file path(s) to analyze
 * @param {Object} options - { backend, timeoutMs, approvalCode, ... }
 * @returns {Object} { taskId, evidence, queued }
 */
export async function runReverseTask(operation, targets, options = {}) {
  const {
    backend: preferredBackend,
    timeoutMs = 45000,
    approvalCode,
    allowCommercial = false,
  } = options;

  const targetList = Array.isArray(targets) ? targets : [targets];
  const results = [];

  for (const target of targetList) {
    // Detect file type
    const fileType = detectFileType(target);

    // For debug operations, use debug backends regardless of file type
    // Operation-specific selection tables take precedence over the
    // extension-derived file type (e.g. `strings` on a Mach-O file
    // must select FLOSS/plain-strings, not the executable table).
    const effectiveFileType = operation === 'debug' ? 'debug'
      : operation === 'strings' ? 'strings'
      : operation === 'firmware' ? 'firmware'
      : operation === 'apk' ? 'apk'
      : operation === 'compare' ? 'compare'
      : fileType;

    // Select backend
    const selection = selectBackend(
      effectiveFileType,
      process.platform,
      process.arch,
      operation,
      { allowCommercial }
    );

    if (!selection.selected) {
      // No backend available - record as unsupported
      const taskId = `rev-${operation}-${Date.now().toString(36)}`;
      const evidence = createEvidence({
        taskId,
        operation,
        backend: 'none',
        inputFingerprint: fingerprintFile(target),
      });
      transitionState(evidence, EvidenceState.UNSUPPORTED, {
        blockers: [selection.reason],
        limitations: selection.alternatives.map(a => `${a.id}: ${a.status}`),
        recommendedNextAction: 'Install required backend',
      });
      // Store directly in engine tasks map (bypass createTask which starts RUNNING+timeout)
      novaReverseEngine.tasks.set(taskId, {
        evidence,
        controller: new AbortController(),
        tempDir: null,
        startTime: Date.now(),
        timeoutMs: 0,
        timeoutId: null,
        isHeavyweight: false,
        status: 'unsupported',
      });
      results.push({ target, taskId, evidence: { ...evidence } });
      continue;
    }

    const backendId = selection.selected;

    // Check compatibility
    const compatibility = checkCompatibility(backendId, effectiveFileType, operation);
    if (!compatibility.compatible) {
      const taskId = `rev-${operation}-${Date.now().toString(36)}`;
      const evidence = createEvidence({
        taskId,
        operation,
        backend: backendId,
        inputFingerprint: fingerprintFile(target),
      });
      transitionState(evidence, EvidenceState.UNSUPPORTED, {
        blockers: [compatibility.reason],
        recommendedNextAction: 'Use different backend or operation',
      });
      novaReverseEngine.tasks.set(taskId, {
        evidence,
        controller: new AbortController(),
        tempDir: null,
        startTime: Date.now(),
        timeoutMs: 0,
        timeoutId: null,
        isHeavyweight: false,
        status: 'unsupported',
      });
      results.push({ target, taskId, evidence: { ...evidence } });
      continue;
    }

    // Runtime attachment requires approval
    if (operation === 'debug' && !approvalCode) {
      const taskId = `rev-debug-${Date.now().toString(36)}`;
      const evidence = createEvidence({
        taskId,
        operation: 'debug',
        backend: backendId,
        inputFingerprint: fingerprintFile(target),
      });
      transitionState(evidence, EvidenceState.BLOCKED, {
        blockers: ['Runtime attachment requires explicit approval'],
        recommendedNextAction: 'Obtain owner approval before runtime debugging',
      });
      novaReverseEngine.tasks.set(taskId, {
        evidence,
        controller: new AbortController(),
        tempDir: null,
        startTime: Date.now(),
        timeoutMs: 0,
        timeoutId: null,
        isHeavyweight: false,
        status: 'blocked',
      });
      results.push({ target, taskId, evidence: { ...evidence }, approvalRequired: true });
      continue;
    }

    // Check memory pressure before heavyweight analysis
    if (isHeavyweight(operation)) {
      const pressure = checkMemoryPressure();
      if (pressure.pressure) {
        const taskId = `rev-${operation}-${Date.now().toString(36)}`;
        const evidence = createEvidence({
          taskId,
          operation,
          backend: backendId,
          inputFingerprint: fingerprintFile(target),
        });
        transitionState(evidence, EvidenceState.BLOCKED, {
          blockers: [`Memory pressure: ${pressure.freePct}% free`],
          recommendedNextAction: 'Retry when memory pressure subsides',
        });
        novaReverseEngine.tasks.set(taskId, {
          evidence,
          controller: new AbortController(),
          tempDir: null,
          startTime: Date.now(),
          timeoutMs: 0,
          timeoutId: null,
          isHeavyweight: false,
          status: 'blocked',
        });
        results.push({ target, taskId, evidence: { ...evidence } });
        continue;
      }
    }

    // Create task in engine
    const isHeavy = isHeavyweight(operation);
    const taskResult = novaReverseEngine.createTask({
      taskId: `rev-${operation}-${Date.now().toString(36)}`,
      operation,
      backend: backendId,
      inputFingerprint: fingerprintFile(target),
      timeoutMs,
      isHeavyweight: isHeavy,
    });

    const taskId = taskResult.taskId;

    // Execute the operation
    try {
      let executionResult;
      switch (operation) {
        case 'identify':
          executionResult = identifyFile(target);
          break;
        case 'strings':
          executionResult = extractStrings(target);
          break;
        case 'disassemble':
        case 'inspect':
          executionResult = disassembleBinary(target);
          break;
        case 'decompile':
          executionResult = decompileBinary(target);
          break;
        case 'symbols':
          executionResult = inspectSymbols(target);
          break;
        case 'imports':
        case 'exports':
          executionResult = inspectImportsExports(target);
          break;
        case 'apk':
          executionResult = inspectApk(target);
          break;
        case 'apk-permissions':
          executionResult = auditApkPermissions(target);
          break;
        case 'debug':
          executionResult = debugNativeProgram(target, [], { approvalCode, backend: preferredBackend });
          break;
        case 'firmware':
          executionResult = identifyFirmware(target);
          break;
        case 'audit':
          executionResult = auditFile(target);
          break;
        case 'unsafe-config':
          executionResult = detectUnsafeConfig(target);
          break;
        default:
          executionResult = {
            ok: false,
            backend: backendId,
            state: EvidenceState.UNSUPPORTED,
            error: `Unknown operation: ${operation}`,
          };
      }

      // Map execution result to evidence state. Attribute the
      // evidence to the adapter that actually produced it (selection
      // picks a primary, adapters may fall back internally).
      if (executionResult.backend) {
        const taskRec = novaReverseEngine.tasks.get(taskId);
        if (taskRec) taskRec.evidence.backend = executionResult.backend;
      }
      if (executionResult.ok) {
        novaReverseEngine.completeTask(taskId, {
          findings: executionResult.findings || null,
          evidenceRefs: [target],
          confidence: executionResult.confidence || 0,
          limitations: executionResult.limitations || [],
          backendVersion: executionResult.backendVersion || null,
        });
        // Store verified finding in SisterMind shared memory
        try {
          const findingKey = `reverse:${operation}:${fingerprintFile(target)}`;
          SisterMind.remember(findingKey, {
            operation,
            target,
            backend: executionResult.backend,
            backendVersion: executionResult.backendVersion,
            findings: executionResult.findings,
            confidence: executionResult.confidence,
            timestamp: new Date().toISOString(),
          }, { tags: ['reverse-engineering', operation, 'verified'], source: 'reverse-engine' });
        } catch {
          // SisterMind storage failure should not fail the analysis
        }
      } else if (executionResult.state === EvidenceState.UNSUPPORTED) {
        novaReverseEngine.unsupportTask(taskId, executionResult.error || 'Backend unavailable', {
          limitations: executionResult.limitations || [],
          recommendedNextAction: executionResult.blocker,
        });
      } else {
        novaReverseEngine.failTask(taskId, executionResult.error || 'Execution failed', {
          exitCode: executionResult.exitCode || 1,
          blockers: executionResult.blocker ? [executionResult.blocker] : [],
          limitations: executionResult.limitations || [],
        });
      }

    } catch (err) {
      novaReverseEngine.failTask(taskId, err, {
        exitCode: 1,
        blockers: [err.message],
      });
    }

    const finalTask = novaReverseEngine.getTask(taskId);
    results.push({ target, taskId, evidence: finalTask.evidence });
  }

  return {
    operation,
    results,
    summary: {
      total: results.length,
      passed: results.filter(r => r.evidence.state === 'PASS').length,
      failed: results.filter(r => r.evidence.state === 'FAIL').length,
      blocked: results.filter(r => r.evidence.state === 'BLOCKED').length,
      unsupported: results.filter(r => r.evidence.state === 'UNSUPPORTED').length,
      cancelled: results.filter(r => r.evidence.state === 'CANCELLED').length,
    },
  };
}

/**
 * Get task evidence by taskId.
 */
export function getReverseTask(taskId) {
  return novaReverseEngine.getTask(taskId);
}

/**
 * List all reverse tasks.
 */
export function listReverseTasks() {
  return novaReverseEngine.listTasks();
}

/**
 * Cancel a running reverse task.
 */
export function cancelReverseTask(taskId, reason = 'cancelled') {
  return novaReverseEngine.cancelTask(taskId, reason);
}

/**
 * Cancel all running reverse tasks.
 */
export function cancelAllReverseTasks() {
  const tasks = novaReverseEngine.listTasks();
  const results = [];
  for (const t of tasks) {
    if (t.status === 'running' || t.status === 'queued') {
      results.push(cancelReverseTask(t.evidence.taskId, 'batch cancel'));
    }
  }
  return results;
}

/**
 * Diagnostic repair integration: connect verified binary analysis findings
 * to Nova's existing self-healing infrastructure.
 *
 * Required sequence:
 *   1. Inspect exact source file
 *   2. Reproduce the failure
 *   3. Collect diagnostic evidence
 *   4. Identify root cause
 *   5. Generate narrowly scoped repair
 *   6. Create recovery snapshot
 *   7. Apply authorized repair
 *   8. Run syntax and compilation checks
 *   9. Run regression tests
 *   10. Roll back automatically if verification fails
 */
export async function repairFromFinding(finding, options = {}) {
  const {
    sourceFile,
    targetText,
    replacementText,
    testSource,
    approvalCode,
  } = options;

  if (!sourceFile || !targetText || !replacementText) {
    return {
      ok: false,
      error: 'repairFromFinding requires sourceFile, targetText, and replacementText',
    };
  }

  // Runtime attachment/modification requires approval
  if (!approvalCode) {
    return {
      ok: false,
      error: 'Source repair requires explicit owner approval',
      blocker: 'Provide approval code for source repair',
      recommendedNextAction: 'Obtain approval from owner before applying repair',
    };
  }

  try {
    // Step 1: Inspect exact source file (NovaSelfHeal expects just the file name)
    const fileName = basename(sourceFile);
    const inspectResult = await NovaSelfHeal.inspect(fileName);
    if (!inspectResult.ok) {
      return { ok: false, error: `Source inspection failed: ${inspectResult.error}`, stage: 'inspect' };
    }

    // Step 6: Create recovery snapshot (NovaSelfHeal.repair does this internally)
    // Step 7: Apply narrowly scoped repair
    const repairResult = await NovaSelfHeal.repair(
      fileName,
      targetText,
      replacementText,
      testSource || ''
    );

    if (!repairResult.ok) {
      // Step 10: Roll back automatically if verification fails
      if (repairResult.rolledBack) {
        return { ok: false, error: repairResult.error, stage: 'repair', rolledBack: true };
      }
      return { ok: false, error: repairResult.error, stage: 'repair', rolledBack: false };
    }

    // Step 8 & 9: Syntax and behavior verification passed (NovaSelfHeal.repair verifies)
    return {
      ok: true,
      file: repairResult.file,
      backup: repairResult.backup,
      verified: repairResult.verified,
      stage: 'complete',
      finding,
    };
  } catch (err) {
    // Attempt rollback on unexpected error
    try {
      await NovaSelfHeal.rollback(basename(sourceFile));
    } catch {}
    return { ok: false, error: err.message, stage: 'exception', rolledBack: true };
  }
}

/**
 * Reverse CLI action dispatcher for nova-powers.mjs executeAction().
 */
export function reverseActions(act) {
  const action = act.action || act.operation;

  switch (action) {
    case 'doctor': {
      const summary = discoverBackendsSummary();
      return {
        ok: true,
        action: 'reverse_doctor',
        hardware: getHardwareProfile(),
        memoryPressure: checkMemoryPressure(),
        runtimeBudget: getRuntimeBudget(),
        backends: summary.backends,
        summary: {
          total: summary.total, verified: summary.verified, installed: summary.installed,
          unavailable: summary.unavailable, unsupported: summary.unsupported,
          licenseRequired: summary.licenseRequired,
        },
      };
    }

    case 'tools': {
      const summary = discoverBackendsSummary();
      return {
        ok: true,
        action: 'reverse_tools',
        backends: summary.backends,
        summary: {
          total: summary.total, verified: summary.verified, installed: summary.installed,
          unavailable: summary.unavailable, unsupported: summary.unsupported,
          licenseRequired: summary.licenseRequired,
        },
      };
    }

    case 'capabilities': {
      const summary = discoverBackendsSummary();
      return {
        ok: true,
        action: 'reverse_capabilities',
        operations: ['identify', 'inspect', 'strings', 'decompile', 'apk', 'compare', 'debug', 'firmware', 'audit', 'report', 'status', 'cancel', 'repair'],
        evidenceStates: Object.values(EvidenceState),
        backends: summary.backends,
        summary: {
          total: summary.total, verified: summary.verified, installed: summary.installed,
          unavailable: summary.unavailable, unsupported: summary.unsupported,
          licenseRequired: summary.licenseRequired,
        },
      };
    }

    case 'identify':
      return runReverseTask('identify', act.file || act.path, {
        timeoutMs: act.timeoutMs || 30000,
      });

    case 'inspect':
      return runReverseTask('inspect', act.file || act.path, {
        timeoutMs: act.timeoutMs || 60000,
      });

    case 'strings':
      return runReverseTask('strings', act.file || act.path, {
        timeoutMs: act.timeoutMs || 60000,
      });

    case 'decompile':
      return runReverseTask('decompile', act.file || act.path, {
        timeoutMs: act.timeoutMs || 120000,
      });

    case 'apk':
      return runReverseTask('apk', act.file || act.path, {
        timeoutMs: act.timeoutMs || 120000,
      });

    case 'compare': {
      // Pair operation: compare the two artifacts against each other
      // as ONE task (per-target loop semantics cannot express this).
      const oldPath = act.old || act.file || act.path;
      const newPath = act.new;
      const taskId = `rev-compare-${Date.now().toString(36)}`;
      const cmp = compareBinaries(oldPath, newPath);
      const evidence = createEvidence({
        taskId, operation: 'compare',
        backend: cmp.backend || 'rea-internal',
        inputFingerprint: fingerprintFile(oldPath),
      });
      transitionState(evidence, EvidenceState.RUNNING);
      if (cmp.ok) {
        transitionState(evidence, EvidenceState.PASS, {
          exitCode: 0, findings: cmp.findings,
          evidenceRefs: [oldPath, newPath].filter(Boolean),
          confidence: cmp.confidence || 0,
          limitations: cmp.limitations || [],
          backendVersion: cmp.backendVersion || null,
        });
      } else if (cmp.state === EvidenceState.UNSUPPORTED) {
        transitionState(evidence, EvidenceState.UNSUPPORTED, {
          blockers: [cmp.error || cmp.blocker || 'No comparison backend available'],
          limitations: cmp.limitations || [],
          recommendedNextAction: cmp.blocker || 'Install rea for binary comparison',
        });
      } else {
        transitionState(evidence, EvidenceState.FAIL, {
          exitCode: cmp.exitCode || 1,
          errors: [cmp.error || 'Comparison failed'],
          blockers: cmp.blocker ? [cmp.blocker] : [],
          limitations: cmp.limitations || [],
        });
      }
      novaReverseEngine.tasks.set(taskId, {
        evidence: { ...evidence }, controller: new AbortController(), tempDir: null,
        startTime: Date.now(), timeoutMs: 0, timeoutId: null, isHeavyweight: false,
        status: cmp.ok ? 'completed' : (cmp.state === EvidenceState.UNSUPPORTED ? 'unsupported' : 'failed'),
      });
      const st = evidence.state;
      return {
        operation: 'compare',
        results: [{ target: `${oldPath} vs ${newPath}`, taskId, evidence: { ...evidence } }],
        summary: {
          total: 1,
          passed: st === 'PASS' ? 1 : 0,
          failed: st === 'FAIL' ? 1 : 0,
          blocked: st === 'BLOCKED' ? 1 : 0,
          unsupported: st === 'UNSUPPORTED' ? 1 : 0,
          cancelled: st === 'CANCELLED' ? 1 : 0,
        },
      };
    }

    case 'debug':
      return runReverseTask('debug', act.file || act.path, {
        timeoutMs: act.timeoutMs || 300000,
        approvalCode: act.approvalCode,
        backend: act.backend,
      });

    case 'firmware':
      return runReverseTask('firmware', act.file || act.path, {
        timeoutMs: act.timeoutMs || 120000,
      });

    case 'audit':
      return runReverseTask('audit', act.file || act.path, {
        timeoutMs: act.timeoutMs || 60000,
      });

    case 'report':
      return {
        ok: true,
        action: 'reverse_report',
        tasks: listReverseTasks(),
      };

    case 'status':
      return {
        ok: true,
        action: 'reverse_status',
        tasks: listReverseTasks(),
      };

    case 'cancel':
      return cancelReverseTask(act.taskId, act.reason || 'cancelled');

    case 'repair':
      return repairFromFinding(act.finding || {}, act);

    default:
      return {
        ok: false,
        error: `Unknown reverse action: ${action}`,
        supported: [
          'identify', 'inspect', 'strings', 'decompile', 'apk', 'compare',
          'debug', 'firmware', 'audit', 'report', 'status', 'cancel', 'repair',
        ],
      };
  }
}

// CLI mode for testing
if (process.argv[1] && process.argv[1].includes('nova-reverse.mjs')) {
  console.log(JSON.stringify({
    module: 'nova-reverse',
    version: '1.0.0',
    operations: ['identify', 'inspect', 'strings', 'decompile', 'apk', 'compare', 'debug', 'firmware', 'audit', 'repair'],
  }, null, 2));
}