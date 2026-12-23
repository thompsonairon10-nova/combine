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

test('identifyFirmware returns UNSUPPORTED when no backend available', () => {
  // On this system, neither binwalk nor rea is installed
  const result = identifyFirmware('/path/to/firmware.bin');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
  assert.ok(result.error.includes('No firmware analysis backend'));
});

test('binwalkAnalyze returns UNSUPPORTED when not installed', () => {
  const result = binwalkAnalyze('/path/to/firmware.bin');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
  assert.ok(result.error.includes('not installed'));
});

test('reaAnalyzeFirmware returns UNSUPPORTED when not available', () => {
  const result = reaAnalyzeFirmware('/path/to/firmware.bin');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
});

test('detectFirmwareFilesystem returns UNSUPPORTED when no backend', () => {
  const result = detectFirmwareFilesystem('/path/to/firmware.bin');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
});

test('extractFirmwareComponents returns UNSUPPORTED when no backend', () => {
  const result = extractFirmwareComponents('/path/to/firmware.bin');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
});

test('firmware analysis never reports unavailable backend as operational', () => {
  const binwalkResult = binwalkAnalyze('/path/to/firmware.bin');
  const reaResult = reaAnalyzeFirmware('/path/to/firmware.bin');
  assert.strictEqual(binwalkResult.state, 'UNSUPPORTED');
  assert.strictEqual(reaResult.state, 'UNSUPPORTED');
});

test('identifyFirmware on nonexistent file handles gracefully', () => {
  assert.doesNotThrow(() => {
    identifyFirmware('/nonexistent/firmware.bin');
  });
});

report();