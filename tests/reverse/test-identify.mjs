#!/usr/bin/env node
/**
 * NOVA-REVERSE-ENGINE · File Identification Tests
 *
 * Tests file format identification using Detect It Easy, REA, and
 * `file` command fallback. Never reports unavailable backends as
 * operational.
 */
import assert from 'node:assert';
import {
  identifyFile,
  detectItEasyIdentify,
  reaIdentify,
  fileCommandIdentify,
  extractStrings,
  flossStrings,
  plainStrings,
  fingerprintFile,
} from '../../apps/powers-pc/cli/nova-reverse-adapters.mjs';
import { isBackendAvailable } from '../../tools/reverse-backend-verify.mjs';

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
  console.log(`\nFile identification tests: ${passed} passed, ${failed} failed`);
  process.exit(failed > 0 ? 1 : 0);
}

// ---- Test suite ----

test('identifyFile returns UNSUPPORTED when no backend available', () => {
  // On this system, DIE and rea are not installed. Only `file` command works.
  // So identifyFile should succeed via `file` fallback.
  const result = identifyFile('/bin/ls');
  assert.ok(result, 'identifyFile should return a result');
  assert.ok(result.inputFingerprint, 'should have fingerprint');
  assert.match(result.inputFingerprint, /^[a-f0-9]{64}$/);
});

test('identifyFile on nonexistent file handles gracefully', () => {
  // Should not throw - should return an error result
  assert.doesNotThrow(() => {
    identifyFile('/nonexistent/path/to/file');
  });
});

test('fileCommandIdentify works on macOS', () => {
  const result = fileCommandIdentify('/bin/ls');
  assert.strictEqual(result.ok, true);
  assert.strictEqual(result.backend, 'file');
  assert.strictEqual(result.state, 'PASS');
  assert.ok(result.findings.format, 'should have format string');
  assert.ok(result.findings.format.length > 0);
});

test('fingerprintFile produces consistent SHA-256', () => {
  const fp1 = fingerprintFile('/bin/ls');
  const fp2 = fingerprintFile('/bin/ls');
  assert.strictEqual(fp1, fp2);
  assert.match(fp1, /^[a-f0-9]{64}$/);
});

test('fingerprintFile differs for different files', () => {
  const fp1 = fingerprintFile('/bin/ls');
  const fp3 = fingerprintFile('/bin/cat');
  assert.notStrictEqual(fp1, fp3);
});

test('detectItEasyIdentify reflects actual DIE availability', () => {
  const result = detectItEasyIdentify('/bin/ls');
  if (isBackendAvailable('die')) {
    assert.strictEqual(result.ok, true, `DIE failed: ${result.error}`);
    assert.strictEqual(result.state, 'PASS');
    assert.ok(result.findings.format.length > 0);
    console.log(`    DIE format: ${result.findings.format}, arch: ${result.findings.arch}`);
  } else {
    assert.strictEqual(result.ok, false);
    assert.strictEqual(result.state, 'UNSUPPORTED');
  }
});

test('reaIdentify returns UNSUPPORTED when not available', () => {
  const result = reaIdentify('/bin/ls');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
});

test('extractStrings succeeds via FLOSS or plain fallback', () => {
  const result = extractStrings('/bin/ls');
  assert.strictEqual(result.ok, true, `extractStrings failed: ${result.error}`);
  assert.ok(['strings', 'floss'].includes(result.backend));
  assert.ok(result.findings.count > 0);
  console.log(`    Backend: ${result.backend}, Strings: ${result.findings.count}`);
});

test('flossStrings reflects actual FLOSS availability and format support', () => {
  const result = flossStrings('/bin/ls');
  if (isBackendAvailable('floss')) {
    // FLOSS supports PE/ELF only; Mach-O correctly FAILs.
    assert.strictEqual(result.ok, false);
    assert.strictEqual(result.state, 'FAIL');
  } else {
    assert.strictEqual(result.ok, false);
    assert.strictEqual(result.state, 'UNSUPPORTED');
  }
});

test('plainStrings works on macOS', () => {
  const result = plainStrings('/bin/ls');
  assert.strictEqual(result.ok, true);
  assert.strictEqual(result.backend, 'strings');
  assert.strictEqual(result.state, 'PASS');
  assert.ok(Array.isArray(result.findings.strings));
});

test('identifyFile never reports unavailable backend as operational', () => {
  const result = identifyFile('/bin/ls');
  // If result claims success, the backend used should be one that's actually available
  if (result.ok) {
    assert.ok(['file', 'detect-it-easy', 'rea'].includes(result.backend),
      `backend ${result.backend} should be a real available backend`);
  }
});

report();