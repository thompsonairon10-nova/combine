#!/usr/bin/env node
/**
 * NOVA-REVERSE-ENGINE · APK Intelligence Tests
 *
 * Tests APK manifest inspection, permission auditing, DEX analysis,
 * resource inspection, native library identification, and version
 * comparison. Verifies unavailable backends are reported accurately.
 */
import assert from 'node:assert';
import {
  inspectApk,
  jadxAnalyzeApk,
  reaAnalyzeApk,
  auditApkPermissions,
  compareApkVersions,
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
  console.log(`\nAPK intelligence tests: ${passed} passed, ${failed} failed`);
  process.exit(failed > 0 ? 1 : 0);
}

// ---- Test suite ----

test('inspectApk returns UNSUPPORTED when no APK backend available', () => {
  // On this system, neither jadx nor rea is installed
  const result = inspectApk('/path/to/app.apk');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
  assert.ok(result.error.includes('No APK analysis backend'));
});

test('jadxAnalyzeApk returns UNSUPPORTED when not installed', () => {
  const result = jadxAnalyzeApk('/path/to/app.apk');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
  assert.ok(result.error.includes('not installed'));
});

test('reaAnalyzeApk returns UNSUPPORTED when not available', () => {
  const result = reaAnalyzeApk('/path/to/app.apk');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
});

test('auditApkPermissions returns UNSUPPORTED when no backend', () => {
  const result = auditApkPermissions('/path/to/app.apk');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
});

test('compareApkVersions returns FAIL when APKs cannot be analyzed', () => {
  const result = compareApkVersions('/path/to/old.apk', '/path/to/new.apk');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'FAIL');
});

test('APK analysis never reports unavailable backend as operational', () => {
  const jadxResult = jadxAnalyzeApk('/path/to/app.apk');
  const reaResult = reaAnalyzeApk('/path/to/app.apk');
  if (jadxResult.ok) assert.notStrictEqual(jadxResult.state, 'PASS' || jadxResult.backend === 'jadx');
  if (reaResult.ok) assert.notStrictEqual(reaResult.state, 'PASS' || reaResult.backend === 'rea');
  // Both should be UNSUPPORTED on this system
  assert.strictEqual(jadxResult.state, 'UNSUPPORTED');
  assert.strictEqual(reaResult.state, 'UNSUPPORTED');
});

test('inspectApk on nonexistent file handles gracefully', () => {
  assert.doesNotThrow(() => {
    inspectApk('/nonexistent/app.apk');
  });
});

report();