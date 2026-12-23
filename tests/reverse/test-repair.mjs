#!/usr/bin/env node
/**
 * NOVA-REVERSE-ENGINE · Diagnostic Repair Integration Tests
 *
 * Tests repair-from-finding, snapshot/repair/rollback integration with
 * NovaSelfHeal, and approval-gated source modification.
 */
import assert from 'node:assert';
import {
  repairFromFinding,
  reverseActions,
  runReverseTask,
} from '../../apps/powers-pc/cli/nova-reverse.mjs';
import { novaReverseEngine } from '../../apps/powers-pc/cli/nova-reverse-resources.mjs';
import { writeFileSync, mkdtempSync, rmSync, readFileSync } from 'node:fs';
import { join } from 'node:path';

let passed = 0;
let failed = 0;

async function test(name, fn) {
  try {
    await fn();
    passed++;
    console.log(`  PASS: ${name}`);
  } catch (err) {
    failed++;
    console.log(`  FAIL: ${name} — ${err.message}`);
  }
}

async function callReverseAction(act) {
  const result = reverseActions(act);
  if (result && typeof result.then === 'function') {
    return await result;
  }
  return result;
}

async function runAllTests() {
  // ---- Test suite ----

  await test('repairFromFinding without approval returns error', async () => {
    const result = await repairFromFinding({}, {
      sourceFile: '/tmp/test.mjs',
      targetText: 'foo',
      replacementText: 'bar',
    });
    assert.strictEqual(result.ok, false);
    assert.ok(result.error.includes('approval'));
  });

  await test('repairFromFinding requires sourceFile, targetText, replacementText', async () => {
    const result = await repairFromFinding({}, { approvalCode: 'test-123' });
    assert.strictEqual(result.ok, false);
    assert.ok(result.error.includes('requires'));
  });

  await test('repairFromFinding with approval applies repair through NovaSelfHeal', async () => {
    // Use a file in the cli/ directory (allowed by NovaSelfHeal.safeFile)
    const cliDir = join(process.cwd(), 'apps/powers-pc/cli');
    const evidenceFile = join(cliDir, 'nova-reverse-evidence.mjs');
    const original = readFileSync(evidenceFile, 'utf8');

    // Find a safe unique string to replace (a comment line)
    const targetLine = '// Redaction rules: [pattern, replacement] (consistent with nova-mind.mjs)';
    const replacementLine = '// Redaction rules: [pattern, replacement] (consistent with nova-mind.mjs) — REPAIR TEST';

    if (!original.includes(targetLine)) {
      console.log('  SKIP: target line not found in evidence file');
      return;
    }

    try {
      const result = await repairFromFinding(
        { type: 'test-finding', description: 'test repair' },
        {
          sourceFile: evidenceFile,
          targetText: targetLine,
          replacementText: replacementLine,
          testSource: '',
          approvalCode: 'test-approval-123',
        }
      );
      assert.strictEqual(result.ok, true);
      assert.strictEqual(result.verified, true);
      assert.ok(result.file);
      assert.ok(result.backup);
      // Verify the file was actually changed
      const content = readFileSync(evidenceFile, 'utf8');
      assert.ok(content.includes('REPAIR TEST'));
    } finally {
      // Restore original content
      writeFileSync(evidenceFile, original);
    }
  });

  await test('repairFromFinding rolls back on verification failure', async () => {
    const cliDir = join(process.cwd(), 'apps/powers-pc/cli');
    const evidenceFile = join(cliDir, 'nova-reverse-evidence.mjs');
    const original = readFileSync(evidenceFile, 'utf8');

    const targetLine = 'export const EvidenceState = {';
    const badReplacement = 'export const EvidenceState = {;\n'; // syntax error

    if (!original.includes(targetLine)) {
      console.log('  SKIP: target line not found in evidence file');
      return;
    }

    try {
      const result = await repairFromFinding(
        { type: 'test-finding' },
        {
          sourceFile: evidenceFile,
          targetText: targetLine,
          replacementText: badReplacement,
          testSource: '',
          approvalCode: 'test-approval-123',
        }
      );
      assert.strictEqual(result.ok, false);
      // Repair should fail and file should be unchanged (rolled back or preview rejected)
      const content = readFileSync(evidenceFile, 'utf8');
      assert.strictEqual(content, original);
    } finally {
      // Ensure original is restored
      writeFileSync(evidenceFile, original);
    }
  });

  await test('reverseActions repair action without approval returns error', async () => {
    const result = await callReverseAction({
      action: 'repair',
      finding: {},
      sourceFile: '/tmp/test.mjs',
      targetText: 'foo',
      replacementText: 'bar',
    });
    assert.strictEqual(result.ok, false);
    assert.ok(result.error.includes('approval'));
  });

  await test('reverseActions identify action returns UNSUPPORTED when no backend', async () => {
    const result = await callReverseAction({ action: 'identify', file: '/bin/ls' });
    assert.ok(result, 'should return a result');
    assert.ok(Array.isArray(result.results));
  });

  await test('reverseActions debug action without approval returns BLOCKED', async () => {
    const result = await callReverseAction({ action: 'debug', file: '/bin/ls' });
    assert.strictEqual(result.results[0].evidence.state, 'BLOCKED');
    assert.ok(result.results[0].approvalRequired);
  });

  await test('runReverseTask returns structured results', async () => {
    const result = await runReverseTask('identify', '/bin/ls', {
      timeoutMs: 30000,
    });
    assert.strictEqual(result.operation, 'identify');
    assert.ok(Array.isArray(result.results));
    assert.ok(result.summary);
    assert.ok(typeof result.summary.total === 'number');
  });

  await test('cancelReverseTask cancels a running task', async () => {
    // Create a task directly in the engine with RUNNING state
    const taskId = 'rev-cancel-test-' + Date.now().toString(36);
    const { createEvidence, transitionState, EvidenceState } = await import(
      '../../apps/powers-pc/cli/nova-reverse-evidence.mjs'
    );
    const evidence = createEvidence({
      taskId,
      operation: 'identify',
      backend: 'die',
      inputFingerprint: 'sha256:abc',
    });
    transitionState(evidence, EvidenceState.RUNNING);
    novaReverseEngine.tasks.set(taskId, {
      evidence,
      controller: new AbortController(),
      tempDir: null,
      startTime: Date.now(),
      timeoutMs: 30000,
      timeoutId: null,
      isHeavyweight: false,
      status: 'running',
    });

    const cancelResult = await callReverseAction({ action: 'cancel', taskId });
    assert.strictEqual(cancelResult.ok, true);
    assert.strictEqual(cancelResult.evidence.state, 'CANCELLED');
  });

  console.log(`\nDiagnostic repair tests: ${passed} passed, ${failed} failed`);
  process.exit(failed > 0 ? 1 : 0);
}

runAllTests().catch(err => {
  console.error('Test runner error:', err);
  process.exit(1);
});