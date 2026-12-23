#!/usr/bin/env node
/**
 * NOVA-REVERSE-ENGINE · Static Analysis Tests
 *
 * Tests binary disassembly, decompilation, symbol inspection,
 * import/export analysis. Verifies unavailable backends are
 * reported accurately.
 */
import assert from 'node:assert';
import {
  disassembleBinary,
  decompileBinary,
  inspectSymbols,
  inspectImportsExports,
  ghidraAnalyze,
  rizinAnalyze,
  peBearAnalyze,
  dnSpyAnalyze,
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
  console.log(`\nStatic analysis tests: ${passed} passed, ${failed} failed`);
  process.exit(failed > 0 ? 1 : 0);
}

// ---- Test suite ----

test('disassembleBinary returns UNSUPPORTED when no backend available', () => {
  const result = disassembleBinary('/bin/ls');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
  assert.ok(result.error.includes('No disassembly backend'));
});

test('decompileBinary returns UNSUPPORTED when no backend available', () => {
  const result = decompileBinary('/bin/ls');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
  assert.ok(result.error.includes('No decompilation backend'));
});

test('ghidraAnalyze returns UNSUPPORTED when not installed', () => {
  const result = ghidraAnalyze('/bin/ls');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
  assert.ok(result.error.includes('not installed'));
});

test('rizinAnalyze returns UNSUPPORTED when not installed', () => {
  const result = rizinAnalyze('/bin/ls');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
  assert.ok(result.error.includes('not installed'));
});

test('peBearAnalyze returns UNSUPPORTED when not installed', () => {
  const result = peBearAnalyze('/bin/ls');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
  assert.ok(result.error.includes('not installed'));
});

test('dnSpyAnalyze returns UNSUPPORTED when not installed', () => {
  const result = dnSpyAnalyze('/bin/ls');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'UNSUPPORTED');
  assert.ok(result.error.includes('not installed'));
});

test('inspectSymbols works with nm on macOS', () => {
  const result = inspectSymbols('/bin/ls');
  assert.strictEqual(result.ok, true);
  assert.strictEqual(result.backend, 'nm');
  assert.strictEqual(result.state, 'PASS');
  assert.ok(Array.isArray(result.findings.symbols));
  assert.ok(result.findings.count >= 0);
});

test('inspectImportsExports works with objdump on macOS', () => {
  const result = inspectImportsExports('/bin/ls');
  assert.strictEqual(result.ok, true);
  assert.strictEqual(result.backend, 'objdump');
  assert.strictEqual(result.state, 'PASS');
  assert.ok(Array.isArray(result.findings.entries));
  assert.ok(result.findings.count >= 0);
});

test('inspectSymbols on nonexistent file returns FAIL', () => {
  const result = inspectSymbols('/nonexistent/file');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'FAIL');
});

test('inspectImportsExports on nonexistent file returns FAIL', () => {
  const result = inspectImportsExports('/nonexistent/file');
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.state, 'FAIL');
});

test('static analysis never reports unavailable backend as operational', () => {
  const backends = ['ghidra', 'rizin', 'pe-bear', 'dnspy'];
  for (const backendId of backends) {
    const result = backendId === 'ghidra' ? ghidraAnalyze('/bin/ls')
      : backendId === 'rizin' ? rizinAnalyze('/bin/ls')
      : backendId === 'pe-bear' ? peBearAnalyze('/bin/ls')
      : dnSpyAnalyze('/bin/ls');
    if (!result.ok) {
      assert.notStrictEqual(result.state, 'PASS', `${backendId} should not report PASS when unavailable`);
    }
  }
});

report();