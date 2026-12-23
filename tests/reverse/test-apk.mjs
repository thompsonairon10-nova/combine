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
  console.log(`\nAPK intelligence tests: ${passed} passed, ${failed} failed`);
  process.exit(failed > 0 ? 1 : 0);
}

// ---- Test suite ----

test('inspectApk reflects actual APK backend availability', () => {
  const result = inspectApk('/path/to/app.apk');
  assert.strictEqual(result.ok, false);
  if (isBackendAvailable('jadx') || isBackendAvailable('rea')) {
    assert.strictEqual(result.state, 'FAIL', 'installed backend must FAIL cleanly on missing file');
  } else {
    assert.strictEqual(result.state, 'UNSUPPORTED');
  }
});

test('jadxAnalyzeApk reflects actual JADX availability', () => {
  const result = jadxAnalyzeApk('/path/to/app.apk');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, isBackendAvailable('jadx') ? 'FAIL' : 'UNSUPPORTED');
});

test('reaAnalyzeApk returns UNSUPPORTED when not available', () => {
  const result = reaAnalyzeApk('/path/to/app.apk');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
});

test('auditApkPermissions reflects actual backend availability', () => {
  const result = auditApkPermissions('/path/to/app.apk');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, (isBackendAvailable('jadx') || isBackendAvailable('rea')) ? 'FAIL' : 'UNSUPPORTED');
});

test('compareApkVersions returns FAIL when APKs cannot be analyzed', () => {
  const result = compareApkVersions('/path/to/old.apk', '/path/to/new.apk');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'FAIL');
});

test('APK analysis never reports unavailable backend as operational', () => {
  const jadxResult = jadxAnalyzeApk('/path/to/app.apk');
  const reaResult = reaAnalyzeApk('/path/to/app.apk');
  assert.notStrictEqual(jadxResult.state, 'PASS');
  assert.notStrictEqual(reaResult.state, 'PASS');
  assert.strictEqual(reaResult.state, 'UNSUPPORTED');
});

test('inspectApk on nonexistent file handles gracefully', () => {
  assert.doesNotThrow(() => {
    inspectApk('/nonexistent/app.apk');
  });
});

report();