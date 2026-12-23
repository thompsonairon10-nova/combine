#!/usr/bin/env node
/**
 * NOVA-REVERSE-ENGINE · Runtime Diagnostics Tests
 *
 * Tests LLDB/GDB debugging, Frida instrumentation, and approval-gated
 * runtime attachment. Verifies unauthorized attachment is rejected.
 */
import assert from 'node:assert';
import {
  fridaAttach,
  lldbDebug,
  gdbDebug,
  debugNativeProgram,
} from '../../apps/powers-pc/cli/nova-reverse-adapters.mjs';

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
  console.log(`\nRuntime diagnostics tests: ${passed} passed, ${failed} failed`);
  process.exit(failed > 0 ? 1 : 0);
}

// ---- Test suite ----

test('fridaAttach returns UNSUPPORTED when not installed', () => {
  const result = fridaAttach('1234');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
  assert.ok(result.error.includes('not installed'));
});

test('debugNativeProgram without approval returns BLOCKED', () => {
  const result = debugNativeProgram('/bin/ls', [], {});
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'BLOCKED');
  assert.ok(result.error.includes('approval'));
});

test('debugNativeProgram with approval uses LLDB if available', () => {
  // LLDB is installed on this system
  const result = debugNativeProgram('/bin/ls', [], { approvalCode: 'test-approval-123' });
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.backend, 'lldb');
  assert.strictEqual(result.state, 'FAIL');
  assert.ok(result.error || result.findings?.output);
});

test('debugNativeProgram with approval on nonexistent program returns FAIL', () => {
  const result = debugNativeProgram('/nonexistent/program', [], { approvalCode: 'test-approval-123' });
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'FAIL');
});

test('gdbDebug returns UNSUPPORTED when not installed', () => {
  const result = gdbDebug('/bin/ls', [], {});
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
  assert.ok(result.error.includes('not installed'));
});

test('lldbDebug handles macOS SIP attach denial gracefully', () => {
  // On macOS with SIP, lldb cannot attach to processes. This should
  // return FAIL, not crash or report success.
  const result = lldbDebug('/bin/ls', [], { timeoutMs: 10000 });
  assert.strictEqual(result.backend, 'lldb');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'FAIL');
  assert.ok(result.error || result.findings?.output);
});

test('runtime attachment requires explicit approval', () => {
  const result = debugNativeProgram('/bin/ls', [], {});
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'BLOCKED');
  assert.ok(result.blocker.includes('approval'));
});

test('runtime diagnostics never reports unavailable backend as operational', () => {
  const fridaResult = fridaAttach('1234');
  const gdbResult = gdbDebug('/bin/ls', [], {});
  // Both should be UNSUPPORTED on this system
  assert.strictEqual(fridaResult.state, 'UNSUPPORTED');
  assert.strictEqual(gdbResult.state, 'UNSUPPORTED');
});

report();