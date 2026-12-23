#!/usr/bin/env node
/**
 * NOVA-REVERSE-ENGINE · Evidence Contract Tests
 *
 * Tests the evidence state machine, redaction, and serialization.
 */
import assert from 'node:assert';
import {
  EvidenceState,
  createEvidence,
  transitionState,
  serializeEvidence,
  fingerprintFile,
  isTerminalState,
  isActiveState,
} from '../../apps/powers-pc/cli/nova-reverse-evidence.mjs';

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
  console.log(`\nEvidence contract tests: ${passed} passed, ${failed} failed`);
  process.exit(failed > 0 ? 1 : 0);
}

// ---- Test suite ----

test('createEvidence returns a PENDING evidence record with all required fields', () => {
  const ev = createEvidence({
    taskId: 'task-1',
    operation: 'identify',
    backend: 'die',
    inputFingerprint: 'sha256:abc123',
  });
  assert.strictEqual(ev.taskId, 'task-1');
  assert.strictEqual(ev.operation, 'identify');
  assert.strictEqual(ev.backend, 'die');
  assert.strictEqual(ev.inputFingerprint, 'sha256:abc123');
  assert.strictEqual(ev.state, EvidenceState.PENDING);
  assert.strictEqual(ev.backendVersion, null);
  assert.strictEqual(ev.exitCode, null);
  assert.strictEqual(ev.durationMs, 0);
  assert.strictEqual(ev.findings, null);
  assert.ok(Array.isArray(ev.evidenceRefs));
  assert.strictEqual(ev.confidence, 0);
  assert.ok(Array.isArray(ev.limitations));
  assert.ok(Array.isArray(ev.errors));
  assert.ok(Array.isArray(ev.blockers));
  assert.strictEqual(ev.recommendedNextAction, null);
  assert.ok(ev.createdAt);
  assert.ok(ev.updatedAt);
});

test('createEvidence throws on missing required fields', () => {
  assert.throws(() => createEvidence({}), /taskId/);
  assert.throws(() => createEvidence({ taskId: 't' }), /operation/);
  assert.throws(() => createEvidence({ taskId: 't', operation: 'op' }), /backend/);
  assert.throws(() => createEvidence({ taskId: 't', operation: 'op', backend: 'b' }), /inputFingerprint/);
});

test('transitionState allows PENDING → RUNNING', () => {
  const ev = createEvidence({ taskId: 't', operation: 'op', backend: 'b', inputFingerprint: 'fp' });
  transitionState(ev, EvidenceState.RUNNING);
  assert.strictEqual(ev.state, EvidenceState.RUNNING);
});

test('transitionState allows RUNNING → PASS with findings', () => {
  const ev = createEvidence({ taskId: 't', operation: 'op', backend: 'b', inputFingerprint: 'fp' });
  transitionState(ev, EvidenceState.RUNNING);
  transitionState(ev, EvidenceState.PASS, {
    exitCode: 0,
    durationMs: 1234,
    findings: { format: 'ELF64', arch: 'x86_64' },
    confidence: 95,
    limitations: ['limited symbols'],
    backendVersion: '1.2.3',
  });
  assert.strictEqual(ev.state, EvidenceState.PASS);
  assert.strictEqual(ev.exitCode, 0);
  assert.strictEqual(ev.durationMs, 1234);
  assert.deepStrictEqual(ev.findings, { format: 'ELF64', arch: 'x86_64' });
  assert.strictEqual(ev.confidence, 95);
  assert.deepStrictEqual(ev.limitations, ['limited symbols']);
  assert.strictEqual(ev.backendVersion, '1.2.3');
});

test('transitionState allows RUNNING → FAIL', () => {
  const ev = createEvidence({ taskId: 't', operation: 'op', backend: 'b', inputFingerprint: 'fp' });
  transitionState(ev, EvidenceState.RUNNING);
  transitionState(ev, EvidenceState.FAIL, {
    exitCode: 1,
    errors: ['backend not found'],
    blockers: ['binary missing'],
  });
  assert.strictEqual(ev.state, EvidenceState.FAIL);
  assert.strictEqual(ev.exitCode, 1);
  assert.deepStrictEqual(ev.errors, ['backend not found']);
  assert.deepStrictEqual(ev.blockers, ['binary missing']);
});

test('transitionState rejects invalid transitions', () => {
  const ev = createEvidence({ taskId: 't', operation: 'op', backend: 'b', inputFingerprint: 'fp' });
  assert.throws(() => transitionState(ev, EvidenceState.PASS), /Invalid state transition/);
  assert.throws(() => transitionState(ev, EvidenceState.VERIFY), /Invalid state transition/);
});

test('transitionState rejects transitions from terminal state', () => {
  const ev = createEvidence({ taskId: 't', operation: 'op', backend: 'b', inputFingerprint: 'fp' });
  transitionState(ev, EvidenceState.RUNNING);
  transitionState(ev, EvidenceState.PASS);
  transitionState(ev, EvidenceState.VERIFY);
  assert.throws(() => transitionState(ev, EvidenceState.RUNNING), /Invalid state transition/);
});

test('CANCELLED state is reachable from RUNNING', () => {
  const ev = createEvidence({ taskId: 't', operation: 'op', backend: 'b', inputFingerprint: 'fp' });
  transitionState(ev, EvidenceState.RUNNING);
  transitionState(ev, EvidenceState.CANCELLED);
  assert.strictEqual(ev.state, EvidenceState.CANCELLED);
});

test('BLOCKED state is reachable from PENDING', () => {
  const ev = createEvidence({ taskId: 't', operation: 'op', backend: 'b', inputFingerprint: 'fp' });
  transitionState(ev, EvidenceState.BLOCKED);
  assert.strictEqual(ev.state, EvidenceState.BLOCKED);
});

test('UNSUPPORTED state is reachable from RUNNING', () => {
  const ev = createEvidence({ taskId: 't', operation: 'op', backend: 'b', inputFingerprint: 'fp' });
  transitionState(ev, EvidenceState.RUNNING);
  transitionState(ev, EvidenceState.UNSUPPORTED);
  assert.strictEqual(ev.state, EvidenceState.UNSUPPORTED);
});

test('serializeEvidence produces valid JSON with all fields', () => {
  const ev = createEvidence({ taskId: 't', operation: 'op', backend: 'b', inputFingerprint: 'fp' });
  const json = serializeEvidence(ev);
  const parsed = JSON.parse(json);
  assert.strictEqual(parsed.taskId, 't');
  assert.strictEqual(parsed.state, 'PENDING');
  assert.ok(parsed.createdAt);
  assert.ok(parsed.updatedAt);
});

test('redactSecrets removes API keys and tokens from findings', () => {
  const ev = createEvidence({ taskId: 't', operation: 'op', backend: 'b', inputFingerprint: 'fp' });
  transitionState(ev, EvidenceState.RUNNING);
  transitionState(ev, EvidenceState.PASS, {
    findings: { apiKey: 'sk-1234567890abcdef', url: 'https://example.com' },
  });
  assert.strictEqual(ev.findings.apiKey, '[redacted]');
  assert.strictEqual(ev.findings.url, 'https://example.com');
});

test('redactSecrets removes Bearer tokens', () => {
  const ev = createEvidence({ taskId: 't', operation: 'op', backend: 'b', inputFingerprint: 'fp' });
  transitionState(ev, EvidenceState.RUNNING);
  transitionState(ev, EvidenceState.PASS, {
    findings: { auth: 'Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.token' },
  });
  assert.match(String(ev.findings.auth), /Bearer \[redacted\]/);
});

test('fingerprintFile produces consistent SHA-256', () => {
  const fp1 = fingerprintFile('/path/to/file', 'content');
  const fp2 = fingerprintFile('/path/to/file', 'content');
  assert.strictEqual(fp1, fp2);
  assert.match(fp1, /^[a-f0-9]{64}$/);

  const fp3 = fingerprintFile('/path/to/file', 'different content');
  assert.notStrictEqual(fp1, fp3);
});

test('isTerminalState returns true only for VERIFY', () => {
  assert.strictEqual(isTerminalState(EvidenceState.VERIFY), true);
  assert.strictEqual(isTerminalState(EvidenceState.PASS), false);
  assert.strictEqual(isTerminalState(EvidenceState.FAIL), false);
  assert.strictEqual(isTerminalState(EvidenceState.PENDING), false);
});

test('isActiveState returns true for PENDING and RUNNING', () => {
  assert.strictEqual(isActiveState(EvidenceState.PENDING), true);
  assert.strictEqual(isActiveState(EvidenceState.RUNNING), true);
  assert.strictEqual(isActiveState(EvidenceState.PASS), false);
  assert.strictEqual(isActiveState(EvidenceState.FAIL), false);
});

report();