#!/usr/bin/env node
/**
 * NOVA-REVERSE-ENGINE · Resource Controls and Execution Engine
 *
 * Hardware detection, memory-pressure monitoring, CPU/memory budgets,
 * execution timeouts, sequential heavyweight analysis, cancellation,
 * temp workspace lifecycle, and output size limits.
 *
 * Optimized for Intel i7-4980HQ, 16 GB RAM, Intel macOS, AVX2/FMA.
 */
import { execFileSync, spawn, spawnSync } from 'node:child_process';
import { mkdtempSync, rmSync, writeFileSync, statSync } from 'node:fs';
import { tmpdir, totalmem, freemem, availableParallelism, cpus } from 'node:os';
import { join } from 'node:path';
import { runtimeBudget } from './nova-runtime-policy.mjs';
import { EvidenceState, createEvidence, transitionState } from './nova-reverse-evidence.mjs';

// ---- Hardware profile ----
const HARDWARE = (() => {
  let cpuBrand = 'unknown';
  let hasAVX2 = false;
  let hasFMA = false;
  try {
    const out = execFileSync('sysctl', ['-n', 'machdep.cpu.brand_string'], {
      encoding: 'utf8', timeout: 5000,
    }).trim();
    cpuBrand = out || 'unknown';
    hasAVX2 = /avx2/i.test(out);
    hasFMA = /fma/i.test(out);
  } catch {}
  let totalMem = 0;
  let freeMem = 0;
  let cpuCount = 1;
  try {
    totalMem = totalmem();
    freeMem = freemem();
    cpuCount = availableParallelism ? availableParallelism() : cpus().length;
  } catch {}
  return { cpuBrand, hasAVX2, hasFMA, totalMem, freeMem, cpus: cpuCount, platform: process.platform };
})();

const MEMORY_PRESSURE_THRESHOLD_FREE = 512 * 1024 * 1024; // 512 MB
const MEMORY_PRESSURE_THRESHOLD_PCT = 0.08; // 8%
const MAX_TEMP_BYTES = 512 * 1024 * 1024; // 512 MB per task

// ---- Task states ----
const tasks = new Map(); // taskId → { evidence, controller, tempDir, startTime, timeoutId }

export function getHardwareProfile() {
  return { ...HARDWARE };
}

let _availCache = { at: 0, bytes: 0 };
// Live available memory. The HARDWARE snapshot froze freemem() at
// module load, so long-lived processes judged pressure from boot-time
// memory forever. On macOS, os.freemem() counts only truly-free pages
// and ignores inactive/speculative (reclaimable) cache — a healthy
// machine idles at ~3% "free" by that measure, permanently blocking
// every heavyweight operation. Available = free + inactive +
// speculative (what the kernel can actually hand to a new process).
export function availableMemBytes() {
  const now = Date.now();
  if (_availCache.bytes && now - _availCache.at < 1000) return _availCache.bytes;
  let bytes = 0;
  try { bytes = freemem(); } catch {}
  if (process.platform === 'darwin') {
    try {
      const out = execFileSync('vm_stat', { encoding: 'utf8', timeout: 3000 });
      const pageSize = Number((out.match(/page size of (\d+) bytes/) || [])[1] || 4096);
      let availPages = 0;
      for (const label of ['Pages free:', 'Pages inactive:', 'Pages speculative:']) {
        const m = out.match(new RegExp(label.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '\\s+(\\d+)'));
        if (m) availPages += Number(m[1]);
      }
      if (availPages > 0) bytes = availPages * pageSize;
    } catch {}
  }
  _availCache = { at: now, bytes };
  return bytes;
}

export function checkMemoryPressure() {
  const { totalMem } = HARDWARE;
  const freeMem = (() => { try { return freemem(); } catch { return HARDWARE.freeMem; } })();
  const availMem = availableMemBytes();
  const pressureByBytes = availMem < MEMORY_PRESSURE_THRESHOLD_FREE;
  const pressureByPct = totalMem > 0 && availMem / totalMem < MEMORY_PRESSURE_THRESHOLD_PCT;
  return {
    pressure: pressureByBytes || pressureByPct,
    freeMem,
    availableMem: availMem,
    totalMem,
    freePct: totalMem > 0 ? (availMem / totalMem * 100).toFixed(1) : 'unknown',
    thresholdBytes: MEMORY_PRESSURE_THRESHOLD_FREE,
    thresholdPct: MEMORY_PRESSURE_THRESHOLD_PCT * 100,
  };
}

export function getRuntimeBudget(lane = 'work', overrides = {}) {
  const pressure = checkMemoryPressure();
  const budget = runtimeBudget(lane, {
    freeBytes: pressure.availableMem,
    totalBytes: pressure.totalMem,
    loadPerCpu: overrides.loadPerCpu,
  });
  return { ...budget, memoryPressure: pressure.pressure };
}

// ---- Heavyweight task serialization ----
let heavyweightLock = null; // taskId currently holding the lock
const heavyweightQueue = []; // queued taskIds waiting for lock

const HEAVYWEIGHT_OPERATIONS = new Set([
  'decompile', 'firmware', 'inspect', 'apk', 'compare', 'debug',
]);

export function isHeavyweight(operation) {
  return HEAVYWEIGHT_OPERATIONS.has(operation);
}

export function acquireHeavyweightLock(taskId) {
  if (heavyweightLock === null) {
    heavyweightLock = taskId;
    return true;
  }
  if (heavyweightLock === taskId) return true;
  heavyweightQueue.push(taskId);
  return false;
}

export function releaseHeavyweightLock(taskId) {
  if (heavyweightLock === taskId) {
    heavyweightLock = null;
    if (heavyweightQueue.length > 0) {
      const next = heavyweightQueue.shift();
      heavyweightLock = next;
      return next; // next task can proceed
    }
  }
  return null;
}

export function waitingForHeavyweightLock(taskId) {
  return heavyweightQueue.includes(taskId);
}

export function getHeavyweightLockHolder() {
  return heavyweightLock;
}

// ---- Temp workspace lifecycle ----
const tempDirs = new Map(); // taskId → tempDir path

export function createTempWorkspace(taskId) {
  const dir = mkdtempSync(join(tmpdir(), `nova-reverse-${taskId}-`));
  tempDirs.set(taskId, dir);
  return dir;
}

export function getTempWorkspace(taskId) {
  return tempDirs.get(taskId);
}

export function cleanupTempWorkspace(taskId) {
  const dir = tempDirs.get(taskId);
  if (dir) {
    try { rmSync(dir, { recursive: true, force: true }); } catch {}
    tempDirs.delete(taskId);
  }
}

export function cleanupAllTempWorkspaces() {
  for (const taskId of tempDirs.keys()) {
    cleanupTempWorkspace(taskId);
  }
}

// ---- Task execution engine ----
export class NovaReverseEngine {
  constructor() {
    this.tasks = tasks;
  }

  /**
   * Create a new analysis task with evidence record.
   */
  createTask({ taskId, operation, backend, inputFingerprint, timeoutMs = 45000, isHeavyweight = false } = {}) {
    if (!taskId) throw new Error('createTask requires taskId');
    if (this.tasks.has(taskId)) throw new Error(`Task ${taskId} already exists`);

    const evidence = createEvidence({ taskId, operation, backend, inputFingerprint });
    transitionState(evidence, EvidenceState.RUNNING);

    const task = {
      evidence,
      controller: new AbortController(),
      tempDir: null,
      startTime: Date.now(),
      timeoutMs,
      timeoutId: null,
      isHeavyweight,
      status: 'running',
    };

    this.tasks.set(taskId, task);

    // Set timeout
    task.timeoutId = setTimeout(() => {
      this.cancelTask(taskId, 'timeout');
    }, timeoutMs);

    // Acquire heavyweight lock if needed
    if (isHeavyweight) {
      const acquired = acquireHeavyweightLock(taskId);
      if (!acquired) {
        task.status = 'queued';
        task.evidence.blockers = [`Waiting for heavyweight lock held by ${getHeavyweightLockHolder()}`];
      }
    }

    return { taskId, evidence: { ...task.evidence }, queued: task.status === 'queued' };
  }

  /**
   * Get task evidence by taskId.
   */
  getTask(taskId) {
    const task = this.tasks.get(taskId);
    return task ? { taskId, evidence: { ...task.evidence }, status: task.status } : null;
  }

  /**
   * List all tasks.
   */
  listTasks() {
    return [...this.tasks.entries()].map(([taskId, task]) => ({
      taskId,
      evidence: { ...task.evidence },
      status: task.status,
    }));
  }

  /**
   * Complete a task successfully.
   */
  completeTask(taskId, results = {}) {
    const task = this.tasks.get(taskId);
    if (!task) throw new Error(`Task ${taskId} not found`);
    if (task.status !== 'running' && task.status !== 'queued') {
      throw new Error(`Task ${taskId} is ${task.status}, cannot complete`);
    }

    clearTimeout(task.timeoutId);
    const durationMs = Date.now() - task.startTime;

    transitionState(task.evidence, EvidenceState.PASS, {
      exitCode: 0,
      durationMs,
      findings: results.findings || null,
      evidenceRefs: results.evidenceRefs || [],
      confidence: results.confidence || 0,
      limitations: results.limitations || [],
      resourceUsage: results.resourceUsage || null,
      recommendedNextAction: results.recommendedNextAction || null,
      backendVersion: results.backendVersion || null,
    });

    task.status = 'completed';

    // Release heavyweight lock
    if (task.isHeavyweight) {
      releaseHeavyweightLock(taskId);
    }

    // Cleanup temp workspace
    if (task.tempDir) {
      cleanupTempWorkspace(taskId);
    }

    return { taskId, evidence: { ...task.evidence } };
  }

  /**
   * Fail a task.
   */
  failTask(taskId, error, results = {}) {
    const task = this.tasks.get(taskId);
    if (!task) throw new Error(`Task ${taskId} not found`);

    clearTimeout(task.timeoutId);
    const durationMs = Date.now() - task.startTime;

    transitionState(task.evidence, EvidenceState.FAIL, {
      exitCode: results.exitCode || 1,
      durationMs,
      errors: [error?.message || String(error)],
      blockers: results.blockers || [],
      limitations: results.limitations || [],
      recommendedNextAction: results.recommendedNextAction || null,
      backendVersion: results.backendVersion || null,
    });

    task.status = 'failed';

    if (task.isHeavyweight) {
      releaseHeavyweightLock(taskId);
    }
    if (task.tempDir) {
      cleanupTempWorkspace(taskId);
    }

    return { taskId, evidence: { ...task.evidence } };
  }

  /**
   * Block a task (e.g., waiting for backend).
   */
  blockTask(taskId, blocker, results = {}) {
    const task = this.tasks.get(taskId);
    if (!task) throw new Error(`Task ${taskId} not found`);

    clearTimeout(task.timeoutId);
    const durationMs = Date.now() - task.startTime;

    transitionState(task.evidence, EvidenceState.BLOCKED, {
      durationMs,
      blockers: [blocker, ...(results.blockers || [])],
      limitations: results.limitations || [],
      recommendedNextAction: results.recommendedNextAction || null,
      backendVersion: results.backendVersion || null,
    });

    task.status = 'blocked';

    if (task.isHeavyweight) {
      releaseHeavyweightLock(taskId);
    }
    if (task.tempDir) {
      cleanupTempWorkspace(taskId);
    }

    return { taskId, evidence: { ...task.evidence } };
  }

  /**
   * Mark a task as unsupported (backend not available).
   */
  unsupportTask(taskId, reason, results = {}) {
    const task = this.tasks.get(taskId);
    if (!task) throw new Error(`Task ${taskId} not found`);

    clearTimeout(task.timeoutId);
    const durationMs = Date.now() - task.startTime;

    transitionState(task.evidence, EvidenceState.UNSUPPORTED, {
      durationMs,
      blockers: [reason],
      limitations: results.limitations || [],
      recommendedNextAction: results.recommendedNextAction || 'Install required backend or use fallback',
    });

    task.status = 'unsupported';

    if (task.isHeavyweight) {
      releaseHeavyweightLock(taskId);
    }
    if (task.tempDir) {
      cleanupTempWorkspace(taskId);
    }

    return { taskId, evidence: { ...task.evidence } };
  }

  /**
   * Cancel a running task.
   */
  cancelTask(taskId, reason = 'cancelled') {
    const task = this.tasks.get(taskId);
    if (!task) return { ok: false, error: `Task ${taskId} not found` };

    clearTimeout(task.timeoutId);

    // Kill controller
    try { task.controller.abort(); } catch {}

    // Kill any child process (tracked via controller)
    // Note: child processes are managed by adapters; they should listen to task.controller.signal

    const durationMs = Date.now() - task.startTime;
    transitionState(task.evidence, EvidenceState.CANCELLED, {
      durationMs,
      blocker: reason,
      recommendedNextAction: 'Retry with adjusted parameters or timeout',
    });

    task.status = 'cancelled';

    if (task.isHeavyweight) {
      releaseHeavyweightLock(taskId);
    }
    if (task.tempDir) {
      cleanupTempWorkspace(taskId);
    }

    return { ok: true, taskId, evidence: { ...task.evidence } };
  }

  /**
   * Check if a task can be cancelled.
   */
  canCancel(taskId) {
    const task = this.tasks.get(taskId);
    if (!task) return false;
    return task.status === 'running' || task.status === 'queued';
  }
}

// Singleton engine instance
export const novaReverseEngine = new NovaReverseEngine();

// CLI mode
if (process.argv[1] && process.argv[1].includes('nova-reverse-resources.mjs')) {
  console.log(JSON.stringify({
    hardware: getHardwareProfile(),
    memoryPressure: checkMemoryPressure(),
    runtimeBudget: getRuntimeBudget(),
  }, null, 2));
}