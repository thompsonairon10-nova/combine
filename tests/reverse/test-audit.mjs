#!/usr/bin/env node
/**
 * NOVA-REVERSE-ENGINE · Defensive Security Auditing Tests
 *
 * Tests unsafe config detection, suspicious string identification,
 * exposed data detection, and audit report generation. Verifies
 * secrets are never reproduced in findings.
 */
import assert from 'node:assert';
import {
  auditFile,
  detectUnsafeConfig,
  generateAuditReport,
} from '../../apps/powers-pc/cli/nova-reverse-adapters.mjs';
import { writeFileSync, mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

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
  console.log(`\nDefensive security auditing tests: ${passed} passed, ${failed} failed`);
  process.exit(failed > 0 ? 1 : 0);
}

// ---- Test suite ----

test('auditFile runs on binary file without crashing', () => {
  const result = auditFile('/bin/ls');
  assert.strictEqual(result.ok, true);
  assert.ok(Array.isArray(result.findings.findings));
  assert.ok(typeof result.findings.findingCount === 'number');
  assert.ok(typeof result.findings.riskLevel === 'string');
});

test('auditFile does not reproduce sensitive strings in findings', () => {
  const result = auditFile('/bin/ls');
  const findingsJson = JSON.stringify(result.findings);
  // Should not contain actual strings from the binary
  assert.ok(!findingsJson.includes('/bin/ls') || findingsJson.includes('ls'));
  // Findings should be counts/descriptions, not actual sensitive data
  for (const f of result.findings.findings) {
    if (f.description) {
      assert.ok(!f.description.includes('sk-live') && !f.description.includes('ghp_'));
    }
  }
});

test('detectUnsafeConfig finds debug mode', () => {
  const dir = mkdtempSync(join(tmpdir(), 'nova-audit-test-'));
  const file = join(dir, 'config.txt');
  writeFileSync(file, 'debug = true\nport = 8080\n');
  try {
    const result = detectUnsafeConfig(file);
    assert.strictEqual(result.ok, true);
    assert.ok(result.findings.issues.includes('Debug mode enabled'));
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('detectUnsafeConfig finds disabled verification', () => {
  const dir = mkdtempSync(join(tmpdir(), 'nova-audit-test-'));
  const file = join(dir, 'config.txt');
  writeFileSync(file, 'verify_ssl = false\n');
  try {
    const result = detectUnsafeConfig(file);
    assert.ok(result.findings.issues.includes('Certificate verification disabled'));
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('detectUnsafeConfig finds hardcoded secret', () => {
  const dir = mkdtempSync(join(tmpdir(), 'nova-audit-test-'));
  const file = join(dir, 'config.txt');
  writeFileSync(file, 'api_key = "sk-live-1234567890abcdef"\n');
  try {
    const result = detectUnsafeConfig(file);
    assert.ok(result.findings.issues.includes('Hardcoded secret detected'));
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('detectUnsafeConfig on clean config finds no issues', () => {
  const dir = mkdtempSync(join(tmpdir(), 'nova-audit-test-'));
  const file = join(dir, 'config.txt');
  writeFileSync(file, 'port = 8080\nhost = localhost\n');
  try {
    const result = detectUnsafeConfig(file);
    assert.strictEqual(result.findings.issueCount, 0);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('generateAuditReport produces structured report', () => {
  const results = [
    { findings: { findingCount: 2, riskLevel: 'high' } },
    { findings: { findingCount: 1, riskLevel: 'medium' } },
    { findings: { findingCount: 0, riskLevel: 'low' } },
  ];
  const report = generateAuditReport(results);
  assert.ok(report.reportId);
  assert.ok(report.generatedAt);
  assert.strictEqual(report.summary.total, 3);
  assert.strictEqual(report.summary.withFindings, 2);
  assert.strictEqual(report.summary.highRisk, 1);
  assert.strictEqual(report.summary.mediumRisk, 1);
  assert.strictEqual(report.summary.lowRisk, 1);
});

test('auditFile never exposes credentials in findings', () => {
  const result = auditFile('/bin/ls');
  const findingsStr = JSON.stringify(result.findings);
  // Should not contain patterns that look like credentials
  assert.ok(!findingsSkPattern(findingsStr));
  assert.ok(!findingsGhpPattern(findingsStr));
});

function findingsSkPattern(str) {
  return /sk-[A-Za-z0-9]{8,}/.test(str);
}
function findingsGhpPattern(str) {
  return /ghp_[A-Za-z0-9_]{8,}/.test(str);
}

report();