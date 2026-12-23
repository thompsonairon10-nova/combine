#!/usr/bin/env node
/**
 * NOVA-REVERSE-ENGINE · Binary Comparison Tests
 *
 * Tests binary/APK comparison, difference detection, and comparison
 * report generation. Verifies unavailable backends are reported
 * accurately.
 */
import assert from 'node:assert';
import {
  compareBinaries,
  reaCompare,
  compareApkVersions,
  generateComparisonReport,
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
  console.log(`\nBinary comparison tests: ${passed} passed, ${failed} failed`);
  process.exit(failed > 0 ? 1 : 0);
}

// ---- Test suite ----

test('compareBinaries returns UNSUPPORTED when rea not available', () => {
  // On this system, rea is not installed
  const result = compareBinaries('/path/to/old.bin', '/path/to/new.bin');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
  assert.ok(result.error.includes('No binary comparison backend'));
});

test('reaCompare returns UNSUPPORTED when not installed', () => {
  const result = reaCompare('/path/to/old.bin', '/path/to/new.bin');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
  assert.ok(result.error.includes('not installed'));
});

test('compareApkVersions returns FAIL when APKs cannot be analyzed', () => {
  const result = compareApkVersions('/path/to/old.apk', '/path/to/new.apk');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'FAIL');
});

test('generateComparisonReport produces structured report', () => {
  const results = [
    { ok: true, state: 'PASS', backend: 'rea' },
    { ok: false, state: 'FAIL', backend: null },
    { ok: false, state: 'UNSUPPORTED', backend: null },
  ];
  const report = generateComparisonReport(results);
  assert.ok(report.reportId);
  assert.ok(report.generatedAt);
  assert.strictEqual(report.summary.totalCompared, 3);
  assert.strictEqual(report.summary.passed, 1);
  assert.strictEqual(report.summary.failed, 2);
  assert.strictEqual(report.summary.unsupported, 1);
});

test('binary comparison never reports unavailable backend as operational', () => {
  const result = reaCompare('/path/to/a', '/path/to/b');
  assert.strictEqual(result.state, 'UNSUPPORTED');
  assert.strictEqual(result.ok, false);
});

test('compareBinaries on nonexistent files handles gracefully', () => {
  // rea not available, so it returns UNSUPPORTED before touching files
  const result = compareBinaries('/nonexistent/a', '/nonexistent/b');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
});

report();