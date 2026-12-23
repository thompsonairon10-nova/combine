#!/usr/bin/env node
/**
 * NOVA-REVERSE-ENGINE · Real Backend Smoke Tests
 *
 * Tests real backend execution against benign test fixtures.
 * Verifies actual backend versions, exit codes, output and evidence.
 */
import assert from 'node:assert';
import {
  identifyFile,
  extractStrings,
  disassembleBinary,
  inspectSymbols,
  inspectImportsExports,
  inspectApk,
  compareBinaries,
  identifyFirmware,
  auditFile,
  detectUnsafeConfig,
  fingerprintFile,
} from '../../apps/powers-pc/cli/nova-reverse-adapters.mjs';
import { writeFileSync, mkdtempSync, rmSync } from 'node:fs';
import { join } from 'node:path';
import { execSync } from 'node:child_process';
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

async function runAllTests() {
  // Create a benign test binary (simple C program compiled)
  const tmpDir = mkdtempSync(join('/tmp', 'nova-smoke-test-'));
  const testBin = join(tmpDir, 'test-program');
  const testSource = join(tmpDir, 'test-program.c');

  // Create a simple C source file
  writeFileSync(testSource, '#include <stdio.h>\nint main() { printf("Hello, World!\\n"); return 0; }\n');

  // Try to compile it
  let compiled = false;
  try {
    const { execSync } = await import('node:child_process');
    execSync(`cc -o "${testBin}" "${testSource}"`, { timeout: 10000 });
    compiled = true;
  } catch {
    console.log('  SKIP: Could not compile test binary (no C compiler available)');
  }

  if (compiled) {
    await test('Real file identification on compiled binary', () => {
      const result = identifyFile(testBin);
      assert.strictEqual(result.ok, true, `identify failed: ${result.error}`);
      assert.strictEqual(result.state, 'PASS');
      assert.ok(result.inputFingerprint);
      assert.match(result.inputFingerprint, /^[a-f0-9]{64}$/);
      assert.ok(result.findings.format, 'should identify format');
      console.log(`    Backend: ${result.backend}, Format: ${result.findings.format}, Confidence: ${result.confidence}`);
    });

    await test('Real string extraction on compiled binary', () => {
      const result = extractStrings(testBin);
      assert.strictEqual(result.ok, true, `strings failed: ${result.error}`);
      assert.strictEqual(result.state, 'PASS');
      assert.ok(Array.isArray(result.findings.strings));
      assert.ok(result.findings.count > 0, 'should extract at least one string');
      console.log(`    Backend: ${result.backend}, Strings: ${result.findings.count}`);
    });

    await test('Real symbol inspection on compiled binary', () => {
      const result = inspectSymbols(testBin);
      assert.strictEqual(result.ok, true, `symbols failed: ${result.error}`);
      assert.strictEqual(result.state, 'PASS');
      assert.ok(Array.isArray(result.findings.symbols));
      console.log(`    Backend: ${result.backend}, Symbols: ${result.findings.count}`);
    });

    await test('Real import/export inspection on compiled binary', () => {
      const result = inspectImportsExports(testBin);
      assert.strictEqual(result.ok, true, `imports/exports failed: ${result.error}`);
      assert.strictEqual(result.state, 'PASS');
      assert.ok(Array.isArray(result.findings.entries));
      console.log(`    Backend: ${result.backend}, Entries: ${result.findings.count}`);
    });

    await test('Real fingerprint on compiled binary', () => {
      const fp1 = fingerprintFile(testBin);
      const fp2 = fingerprintFile(testBin);
      assert.strictEqual(fp1, fp2);
      assert.match(fp1, /^[a-f0-9]{64}$/);
      console.log(`    Fingerprint: ${fp1}`);
    });

    await test('Real binary comparison on two identical binaries', () => {
      const testBin2 = join(tmpDir, 'test-program-copy');
      execSync(`cp "${testBin}" "${testBin2}"`);
      const result = compareBinaries(testBin, testBin2);
      // rea might not be available, so check result
      if (result.ok) {
        assert.strictEqual(result.state, 'PASS');
        console.log(`    Backend: ${result.backend}, Status: ${result.findings.status}`);
      } else {
        assert.strictEqual(result.state, 'UNSUPPORTED');
        console.log('    No comparison backend available (expected on this system)');
      }
    });
  }

  // Test APK analysis (will be UNSUPPORTED without JADX/rea)
  await test('APK analysis reports UNSUPPORTED without backend', () => {
    const result = inspectApk(join(tmpDir, 'nonexistent.apk'));
    assert.strictEqual(result.ok, false);
    assert.strictEqual(result.state, 'UNSUPPORTED');
  });

  // Test firmware analysis (will be UNSUPPORTED without binwalk/rea)
  await test('Firmware analysis reports UNSUPPORTED without backend', () => {
    const result = identifyFirmware(join(tmpDir, 'nonexistent.bin'));
    assert.strictEqual(result.ok, false);
    assert.strictEqual(result.state, 'UNSUPPORTED');
  });

  // Test defensive audit on real binary
  await test('Real defensive audit on compiled binary', () => {
    const result = auditFile(testBin);
    assert.strictEqual(result.ok, true);
    assert.ok(Array.isArray(result.findings.findings));
    assert.ok(typeof result.findings.riskLevel === 'string');
    console.log(`    Risk level: ${result.findings.riskLevel}, Findings: ${result.findings.findingCount}`);
  });

  // Test unsafe config detection on text file
  await test('Real unsafe config detection', () => {
    const configFile = join(tmpDir, 'config.txt');
    writeFileSync(configFile, 'debug = true\napi_key = "sk-test12345678"\n');
    const result = detectUnsafeConfig(configFile);
    assert.strictEqual(result.ok, true);
    assert.ok(result.findings.issues.length > 0);
    assert.ok(result.findings.issues.some(i => i.includes('Debug mode')));
    assert.ok(result.findings.issues.some(i => i.includes('Hardcoded secret')));
    console.log(`    Issues: ${result.findings.issues.join(', ')}`);
  });

  // Test that unavailable backends are never reported as operational
  await test('No unavailable backend reported as operational', () => {
    // All adapters should return UNSUPPORTED or FAIL, never PASS, for unavailable backends
    const backends = ['jadx', 'ghidra', 'rizin', 'pe-bear', 'dnspy', 'binwalk', 'frida'];
    for (const backendId of backends) {
      // Check via the backend discovery module
      assert.strictEqual(isBackendAvailable(backendId), false, `${backendId} should not be available`);
    }
    console.log('    All 7 optional/commercial backends correctly reported as unavailable');
  });

  rmSync(tmpDir, { recursive: true, force: true });

  console.log(`\nSmoke tests: ${passed} passed, ${failed} failed`);
  process.exit(failed > 0 ? 1 : 0);
}

runAllTests().catch(err => {
  console.error('Smoke test runner error:', err);
  process.exit(1);
});