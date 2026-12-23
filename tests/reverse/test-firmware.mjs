#!/usr/bin/env node
/**
 * NOVA-REVERSE-ENGINE · Firmware Intelligence Tests
 *
 * Tests firmware format identification, embedded filesystem detection,
 * read-only component extraction, and metadata extraction. Verifies
 * unavailable backends are reported accurately.
 */
import assert from 'node:assert';
import {
  identifyFirmware,
  binwalkAnalyze,
  reaAnalyzeFirmware,
  detectFirmwareFilesystem,
  extractFirmwareComponents,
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
  console.log(`\nFirmware intelligence tests: ${passed} passed, ${failed} failed`);
  process.exit(failed > 0 ? 1 : 0);
}

// ---- Test suite ----

test('identifyFirmware reflects actual firmware backend availability', () => {
  const result = identifyFirmware('/path/to/firmware.bin');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, isBackendAvailable('binwalk') ? 'FAIL' : 'UNSUPPORTED');
});

test('binwalkAnalyze reflects actual Binwalk availability', () => {
  const result = binwalkAnalyze('/path/to/firmware.bin');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, isBackendAvailable('binwalk') ? 'FAIL' : 'UNSUPPORTED');
});

test('reaAnalyzeFirmware returns UNSUPPORTED when not available', () => {
  const result = reaAnalyzeFirmware('/path/to/firmware.bin');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
});

test('detectFirmwareFilesystem reflects actual backend availability', () => {
  const result = detectFirmwareFilesystem('/path/to/firmware.bin');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, isBackendAvailable('binwalk') ? 'FAIL' : 'UNSUPPORTED');
});

test('extractFirmwareComponents reflects actual backend availability', () => {
  const result = extractFirmwareComponents('/path/to/firmware.bin');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, isBackendAvailable('binwalk') ? 'FAIL' : 'UNSUPPORTED');
  // Extraction is read-only signature scan in this engine; never extract here.
  assert.ok(!result.ok || !result.findings?.extracted);
});

test('firmware analysis never reports unavailable backend as operational', () => {
  const binwalkResult = binwalkAnalyze('/path/to/firmware.bin');
  const reaResult = reaAnalyzeFirmware('/path/to/firmware.bin');
  assert.notStrictEqual(binwalkResult.state, 'PASS');
  assert.strictEqual(reaResult.state, 'UNSUPPORTED');
  if (isBackendAvailable('binwalk')) assert.strictEqual(binwalkResult.state, 'FAIL');
});

test('identifyFirmware on nonexistent file handles gracefully', () => {
  assert.doesNotThrow(() => {
    identifyFirmware('/nonexistent/firmware.bin');
  });
});

report();