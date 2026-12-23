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
import { execSync } from 'node:child_process';
import { mkdtempSync, writeFileSync, rmSync, existsSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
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
  console.log(`\nStatic analysis tests: ${passed} passed, ${failed} failed`);
  process.exit(failed > 0 ? 1 : 0);
}

// ---- Test suite ----

test('disassembleBinary uses real backend when available', () => {
  const result = disassembleBinary('/bin/ls');
  if (isBackendAvailable('rizin') || isBackendAvailable('ghidra')) {
    assert.notStrictEqual(result.state, 'UNSUPPORTED', `expected real analysis, got UNSUPPORTED: ${result.error}`);
  } else {
    assert.strictEqual(result.state, 'UNSUPPORTED');
  }
});

test('decompileBinary uses real backend when available', () => {
  const result = decompileBinary('/bin/ls');
  if (isBackendAvailable('ghidra') || isBackendAvailable('rizin')) {
    assert.notStrictEqual(result.state, 'UNSUPPORTED', `expected real analysis, got UNSUPPORTED: ${result.error}`);
    if (result.ok) assert.ok(result.findings);
  } else {
    assert.strictEqual(result.state, 'UNSUPPORTED');
  }
});

test('ghidraAnalyze runs real headless analysis when installed', () => {
  if (!isBackendAvailable('ghidra')) {
    const result = ghidraAnalyze('/bin/ls');
    assert.strictEqual(result.ok, false);
    assert.strictEqual(result.state, 'UNSUPPORTED');
    return;
  }
  // Ghidra import fails on FAT /bin/ls; use a freshly compiled thin binary.
  const dir = mkdtempSync(join(tmpdir(), 'nova-ghidra-test-'));
  try {
    const src = join(dir, 't.c');
    const bin = join(dir, 't');
    writeFileSync(src, 'int helper(){return 42;}\nint main(){return helper();}\n');
    execSync(`cc -o "${bin}" "${src}"`, { timeout: 30000 });
    assert.ok(existsSync(bin), 'fixture binary compiled');
    const result = ghidraAnalyze(bin);
    assert.strictEqual(result.ok, true, `ghidra failed: ${result.error}`);
    assert.strictEqual(result.state, 'PASS');
    assert.ok(result.findings.functionCount > 0, 'expected discovered functions');
    console.log(`    Ghidra functions: ${result.findings.functionCount}, imports: ${result.findings.importCount}`);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('rizinAnalyze runs real analysis when installed', () => {
  const result = rizinAnalyze('/bin/ls');
  if (isBackendAvailable('rizin')) {
    assert.strictEqual(result.ok, true, `rizin failed: ${result.error}`);
    assert.ok(result.findings.functionCount >= 0);
    console.log(`    Rizin functions: ${result.findings.functionCount}`);
  } else {
    assert.strictEqual(result.ok, false);
    assert.strictEqual(result.state, 'UNSUPPORTED');
  }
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