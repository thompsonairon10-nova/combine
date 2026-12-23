#!/usr/bin/env node
/**
 * NOVA-REVERSE-ENGINE · Resource Controls and Execution Engine Tests
 *
 * Tests hardware detection, memory pressure, runtime budgets, task
 * lifecycle (create/complete/fail/block/cancel), heavyweight
 * serialization, timeout, and temp workspace cleanup.
 */
import assert from 'node:assert';
import {
  getHardwareProfile,
  checkMemoryPressure,
  getRuntimeBudget,
  isHeavyweight,
  acquireHeavyweightLock,
  releaseHeavyweightLock,
  cleanupAllTempWorkspaces,
  novaReverseEngine,
} from '../../apps/powers-pc/cli/nova-reverse-resources.mjs';

let passed = 0;
let failed = 0;

function test(name, fn) {
  try {
    fn();
    passed++;
    console.log(`  PASS: ${name}`);
  } catch (err) {
    failed++;
    console.log(`  FAIL: ${name} — ${err.message}`);
  }
}

function report() {
  console.log(`\nResource control tests: ${passed} passed, ${failed} failed`);
  process.exit(failed > 0 ? 1 : 0);
}

// ---- Test suite ----

test('getHardwareProfile returns hardware info', () => {
  const hw = getHardwareProfile();
  assert.ok(hw.cpuBrand, 'cpuBrand should be set');
  assert.strictEqual(typeof hw.hasAVX2, 'boolean');
  assert.strictEqual(typeof hw.hasFMA, 'boolean');
  assert.ok(typeof hw.totalMem === 'number');
  assert.ok(typeof hw.freeMem === 'number');
  assert.ok(typeof hw.cpus === 'number' && hw.cpus >= 1);
  assert.ok(hw.platform === 'darwin' || hw.platform === 'linux' || hw.platform === 'win32');
});

test('checkMemoryPressure returns pressure status', () => {
  const pressure = checkMemoryPressure();
  assert.strictEqual(typeof pressure.pressure, 'boolean');
  assert.ok(typeof pressure.freeMem === 'number');
  assert.ok(typeof pressure.totalMem === 'number');
  assert.ok(typeof pressure.freePct === 'string');
  assert.ok(typeof pressure.thresholdBytes === 'number');
  assert.ok(typeof pressure.thresholdPct === 'number');
});

test('getRuntimeBudget returns budget with memory pressure', () => {
  const budget = getRuntimeBudget('work');
  assert.ok(typeof budget.contextTokens === 'number');
  assert.ok(typeof budget.effort === 'string');
  assert.ok(typeof budget.outputTokens === 'number');
  assert.strictEqual(typeof budget.memoryPressure, 'boolean');
});

test('isHeavyweight returns true for heavyweight operations', () => {
  assert.strictEqual(isHeavyweight('decompile'), true);
  assert.strictEqual(isHeavyweight('firmware'), true);
  assert.strictEqual(isHeavyweight('inspect'), true);
  assert.strictEqual(isHeavyweight('apk'), true);
  assert.strictEqual(isHeavyweight('compare'), true);
  assert.strictEqual(isHeavyweight('debug'), true);
  assert.strictEqual(isHeavyweight('identify'), false);
  assert.strictEqual(isHeavyweight('strings'), false);
});

test('heavyweight lock acquisition and release', () => {
  // Clean up any stale state from prior tests
  const lock1 = acquireHeavyweightLock('task-a');
  assert.strictEqual(lock1, true, 'first acquisition should succeed');
  const lock2 = acquireHeavyweightLock('task-b');
  assert.strictEqual(lock2, false, 'second acquisition should fail (queued)');
  // Releasing task-a promotes task-b from queue
  const released = releaseHeavyweightLock('task-a');
  assert.strictEqual(released, 'task-b', 'releasing holder promotes queued task');
  // task-b now holds the lock
  const released2 = releaseHeavyweightLock('task-b');
  assert.strictEqual(released2, null, 'no more queued tasks, returns null');
  // Releasing non-holder returns null
  const released3 = releaseHeavyweightLock('task-a');
  assert.strictEqual(released3, null, 'releasing non-holder returns null');
});

test('novaReverseEngine createTask creates PENDING/RUNNING task', () => {
  const result = novaReverseEngine.createTask({
    taskId: 'test-task-1',
    operation: 'identify',
    backend: 'die',
    inputFingerprint: 'sha256:abc',
    timeoutMs: 5000,
    isHeavyweight: false,
  });
  assert.strictEqual(result.taskId, 'test-task-1');
  assert.strictEqual(result.evidence.state, 'RUNNING');
  assert.strictEqual(result.queued, false);
  const task = novaReverseEngine.getTask('test-task-1');
  assert.ok(task, 'task should be retrievable');
  assert.strictEqual(task.status, 'running');
});

test('novaReverseEngine completeTask transitions to PASS', () => {
  const result = novaReverseEngine.completeTask('test-task-1', {
    findings: { format: 'ELF64' },
    confidence: 90,
  });
  assert.strictEqual(result.evidence.state, 'PASS');
  assert.strictEqual(result.evidence.exitCode, 0);
  assert.ok(result.evidence.durationMs >= 0);
  assert.deepStrictEqual(result.evidence.findings, { format: 'ELF64' });
  assert.strictEqual(result.evidence.confidence, 90);
});

test('novaReverseEngine failTask transitions to FAIL', () => {
  const result = novaReverseEngine.createTask({
    taskId: 'test-task-2',
    operation: 'inspect',
    backend: 'ghidra',
    inputFingerprint: 'sha256:def',
    timeoutMs: 5000,
    isHeavyweight: false,
  });
  const failResult = novaReverseEngine.failTask('test-task-2', new Error('backend not found'), {
    exitCode: 1,
    blockers: ['binary missing'],
  });
  assert.strictEqual(failResult.evidence.state, 'FAIL');
  assert.strictEqual(failResult.evidence.exitCode, 1);
  assert.deepStrictEqual(failResult.evidence.errors, ['backend not found']);
  assert.deepStrictEqual(failResult.evidence.blockers, ['binary missing']);
});

test('novaReverseEngine cancelTask transitions to CANCELLED', () => {
  const result = novaReverseEngine.createTask({
    taskId: 'test-task-3',
    operation: 'debug',
    backend: 'lldb',
    inputFingerprint: 'sha256:ghi',
    timeoutMs: 30000,
    isHeavyweight: true,
  });
  const cancelResult = novaReverseEngine.cancelTask('test-task-3', 'user cancelled');
  assert.strictEqual(cancelResult.ok, true);
  assert.strictEqual(cancelResult.evidence.state, 'CANCELLED');
  const task = novaReverseEngine.getTask('test-task-3');
  assert.strictEqual(task.status, 'cancelled');
});

test('novaReverseEngine canCancel returns correct values', () => {
  assert.strictEqual(novaReverseEngine.canCancel('test-task-3'), false, 'cancelled task cannot be cancelled');
  assert.strictEqual(novaReverseEngine.canCancel('nonexistent'), false);
});

test('novaReverseEngine blockTask transitions to BLOCKED', () => {
  const result = novaReverseEngine.createTask({
    taskId: 'test-task-4',
    operation: 'firmware',
    backend: 'binwalk',
    inputFingerprint: 'sha256:jkl',
    timeoutMs: 5000,
    isHeavyweight: true,
  });
  const blockResult = novaReverseEngine.blockTask('test-task-4', 'waiting for backend');
  assert.strictEqual(blockResult.evidence.state, 'BLOCKED');
  assert.deepStrictEqual(blockResult.evidence.blockers, ['waiting for backend']);
});

test('novaReverseEngine unsupportTask transitions to UNSUPPORTED', () => {
  const result = novaReverseEngine.createTask({
    taskId: 'test-task-5',
    operation: 'apk',
    backend: 'jadx',
    inputFingerprint: 'sha256:mno',
    timeoutMs: 5000,
    isHeavyweight: true,
  });
  const unsupportResult = novaReverseEngine.unsupportTask('test-task-5', 'jadx not installed');
  assert.strictEqual(unsupportResult.evidence.state, 'UNSUPPORTED');
  assert.deepStrictEqual(unsupportResult.evidence.blockers, ['jadx not installed']);
});

test('listTasks returns all tasks', () => {
  const tasks = novaReverseEngine.listTasks();
  assert.ok(Array.isArray(tasks));
  assert.ok(tasks.length >= 5, `expected at least 5 tasks, got ${tasks.length}`);
});

test('cleanupAllTempWorkspaces runs without error', () => {
  assert.doesNotThrow(() => cleanupAllTempWorkspaces());
});

test('createTask throws on duplicate taskId', () => {
  assert.throws(() => {
    novaReverseEngine.createTask({
      taskId: 'test-task-1', // already exists (completed)
      operation: 'identify',
      backend: 'die',
      inputFingerprint: 'sha256:dup',
    });
  }, /already exists/);
});

test('completeTask throws on non-existent task', () => {
  assert.throws(() => {
    novaReverseEngine.completeTask('nonexistent', {});
  }, /not found/);
});

test('cancelTask returns ok:false for non-existent task', () => {
  const result = novaReverseEngine.cancelTask('nonexistent');
  assert.strictEqual(result.ok, false);
  assert.ok(result.error.includes('not found'));
});

report();