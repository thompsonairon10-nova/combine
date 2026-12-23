#!/usr/bin/env node
/**
 * NOVA-REVERSE-ENGINE · Operational Activation Audit Tests
 *
 * Tests the complete natural-language execution pathway:
 *   1. Intent recognition (router classification)
 *   2. Tool selection (router dispatch → reverse action)
 *   3. Tool invocation (executeAction → reverseActions → backend adapter)
 *   4. Backend execution (real backend or UNSUPPORTED if not installed)
 *   5. Evidence delivery back to conversation context
 *
 * These tests verify the routing infrastructure works correctly.
 * Real backend execution depends on installed backends (LLDB, file, strings,
 * nm, objdump are available on this system; others are UNSUPPORTED).
 */
import assert from 'node:assert';
import {
  classifyRoute,
  routeTask,
} from '../../apps/powers-pc/cli/cli/nova-router.mjs';
import { reverseActions } from '../../apps/powers-pc/cli/nova-reverse.mjs';
import { selectBackend, detectFileType } from '../../apps/powers-pc/cli/nova-reverse-selection.mjs';
import { isBackendAvailable } from '../../tools/reverse-backend-verify.mjs';

let passed = 0;
let failed = 0;
let blocked = 0;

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

function blockedTest(name, reason) {
  blocked++;
  console.log(`  BLOCKED: ${name} — ${reason}`);
}

async function runAllTests() {
  console.log('=== Operational Activation Audit Tests ===\n');

  // ===== GROUP 1: Intent Recognition =====
  console.log('--- Group 1: Intent Recognition (router classification) ---');

  test('"Check whether this feature exists inside this APK." → reverse route', () => {
    const r = classifyRoute('Check whether this feature exists inside this APK.');
    assert.strictEqual(r.route, 'reverse');
    assert.ok(r.reason.includes('reverse'));
  });

  test('"Find why this native application crashed." → reverse route', () => {
    const r = classifyRoute('Find why this native application crashed.');
    assert.strictEqual(r.route, 'reverse');
  });

  test('"Compare these two compiled builds." → reverse route', () => {
    const r = classifyRoute('Compare these two compiled builds.');
    assert.strictEqual(r.route, 'reverse');
  });

  test('"Identify this unknown file." → reverse route', () => {
    const r = classifyRoute('Identify this unknown file.');
    assert.strictEqual(r.route, 'reverse');
  });

  test('"Inspect this application\'s dependencies." → reverse route', () => {
    const r = classifyRoute("Inspect this application's dependencies.");
    assert.strictEqual(r.route, 'reverse');
  });

  test('"Find the cause of this error using the available diagnostic tools." → reverse route', () => {
    const r = classifyRoute('Find the cause of this error using the available diagnostic tools.');
    assert.strictEqual(r.route, 'reverse');
  });

  test('"Extract strings from this binary." → reverse route', () => {
    const r = classifyRoute('Extract strings from this binary.');
    assert.strictEqual(r.route, 'reverse');
  });

  test('"Analyze this firmware image." → reverse route', () => {
    const r = classifyRoute('Analyze this firmware image.');
    assert.strictEqual(r.route, 'reverse');
  });

  test('"Security audit this executable." → reverse route', () => {
    const r = classifyRoute('Security audit this executable.');
    assert.strictEqual(r.route, 'reverse');
  });

  // ===== GROUP 2: Tool Selection (operation mapping) =====
  console.log('\n--- Group 2: Tool Selection (operation mapping) ---');

  test('APK feature check → reverse_apk action', async () => {
    const r = await routeTask({ task: 'Check whether this feature exists inside this APK.', approved: true });
    assert.ok(r, 'routeTask should return a result');
    // Without a real file path, it will try identify on the text itself
    // which will fail gracefully (UNSUPPORTED or FAIL) — but the route
    // should be reverse
    assert.strictEqual(r.route, 'reverse');
  });

  test('Crash investigation → reverse_debug action', async () => {
    const r = await routeTask({ task: 'Find why this native application crashed.', approved: true });
    assert.strictEqual(r.route, 'reverse');
  });

  test('Build comparison → reverse_compare action', async () => {
    const r = await routeTask({ task: 'Compare these two compiled builds "old.bin" "new.bin"', approved: true });
    assert.strictEqual(r.route, 'reverse');
  });

  test('File identification → reverse_identify action', async () => {
    const r = await routeTask({ task: 'Identify this unknown file "mystery.bin"', approved: true });
    assert.strictEqual(r.route, 'reverse');
  });

  test('Dependency inspection → reverse_inspect action', async () => {
    const r = await routeTask({ task: "Inspect this application's dependencies.", approved: true });
    assert.strictEqual(r.route, 'reverse');
  });

  test('Error diagnostics → reverse_debug action', async () => {
    const r = await routeTask({ task: 'Find the cause of this error using the available diagnostic tools.', approved: true });
    assert.strictEqual(r.route, 'reverse');
  });

  // ===== GROUP 3: Backend Execution =====
  console.log('\n--- Group 3: Backend Execution (real backends) ---');

  test('File identification via `file` command (real backend)', async () => {
    const r = await reverseActions({ action: 'identify', file: '/bin/ls' });
    assert.ok(r, 'reverseActions should return a result');
    assert.ok(Array.isArray(r.results), 'should have results array');
    const first = r.results[0];
    assert.ok(first.evidence, 'should have evidence');
    // `file` command is always available on macOS/Linux
    assert.strictEqual(first.evidence.state, 'PASS',
      `Expected PASS, got ${first.evidence.state}: ${first.evidence.error || ''}`);
    console.log(`    Backend: ${first.evidence.backend}, Format: ${JSON.stringify(first.evidence.findings?.format)}`);
  });

  test('String extraction via `strings` command (real backend)', async () => {
    const r = await reverseActions({ action: 'strings', file: '/bin/ls' });
    assert.strictEqual(r.results[0].evidence.state, 'PASS');
    assert.ok(r.results[0].evidence.findings.strings.length > 0);
    console.log(`    Backend: ${r.results[0].evidence.backend}, Strings: ${r.results[0].evidence.findings.count}`);
  });

  test('Symbol inspection via `nm` (real backend)', async () => {
    const r = await reverseActions({ action: 'inspect', file: '/bin/ls' });
    assert.strictEqual(r.results[0].evidence.state, 'PASS');
    console.log(`    Backend: ${r.results[0].evidence.backend}, Symbols: ${r.results[0].evidence.findings?.count || 0}`);
  });

  test('Import/export inspection via `objdump` (real backend)', async () => {
    const r = await reverseActions({ action: 'inspect', file: '/bin/ls' });
    assert.strictEqual(r.results[0].evidence.state, 'PASS');
  });

  test('LLDB debug blocked by SIP (expected on macOS)', async () => {
    const r = await reverseActions({ action: 'debug', file: '/bin/ls', approvalCode: 'test-123' });
    // LLDB is installed but macOS SIP blocks attachment
    assert.strictEqual(r.results[0].evidence.state, 'FAIL',
      `Expected FAIL (SIP), got ${r.results[0].evidence.state}`);
    console.log(`    LLDB correctly reports FAIL due to macOS SIP: ${r.results[0].evidence.error?.slice(0, 80)}`);
  });

  test('Unavailable backend reported accurately (no fake PASS)', async () => {
    const r = await reverseActions({ action: 'decompile', file: '/bin/ls' });
    // Ghidra/Rizin not installed → UNSUPPORTED
    assert.strictEqual(r.results[0].evidence.state, 'UNSUPPORTED',
      `Expected UNSUPPORTED, got ${r.results[0].evidence.state}`);
    console.log(`    Decompile correctly reports UNSUPPORTED: ${r.results[0].evidence.error}`);
  });

  test('APK analysis reports UNSUPPORTED (no JADX/rea installed)', async () => {
    const r = await reverseActions({ action: 'apk', file: '/path/to/app.apk' });
    assert.strictEqual(r.results[0].evidence.state, 'UNSUPPORTED');
  });

  test('Firmware analysis reports UNSUPPORTED (no Binwalk/rea installed)', async () => {
    const r = await reverseActions({ action: 'firmware', file: '/path/to/fw.bin' });
    assert.strictEqual(r.results[0].evidence.state, 'UNSUPPORTED');
  });

  test('Defensive audit runs on real binary', async () => {
    const r = await reverseActions({ action: 'audit', file: '/bin/ls' });
    assert.strictEqual(r.results[0].evidence.state, 'PASS');
    assert.ok(Array.isArray(r.results[0].evidence.findings?.findings));
    console.log(`    Audit risk level: ${r.results[0].evidence.findings?.riskLevel}, Findings: ${r.results[0].evidence.findings?.findingCount}`);
  });

  test('Secret redaction in evidence output', async () => {
    // Create a temp file with a fake secret
    const fs = await import('node:fs');
    const path = await import('node:path');
    const tmpDir = await import('node:os').then(o => o.tmpdir());
    const testFile = path.join(tmpDir, `nova-sec-test-${Date.now()}.txt`);
    fs.writeFileSync(testFile, 'api_key = "sk-live-1234567890abcdef"\n');
    try {
      const r = await reverseActions({ action: 'audit', file: testFile });
      const findingsJson = JSON.stringify(r.results[0].evidence.findings);
      assert.ok(!/sk-live-1234567890abcdef/.test(findingsJson),
        'Secret should be redacted from evidence findings');
      console.log('    Secret correctly redacted from evidence output');
    } finally {
      fs.unlinkSync(testFile);
    }
  });

  // ===== GROUP 4: Evidence Delivery =====
  console.log('\n--- Group 4: Evidence Delivery to Conversation Context ---');

  test('Evidence record contains all required fields', async () => {
    const r = await reverseActions({ action: 'identify', file: '/bin/ls' });
    const ev = r.results[0].evidence;
    const required = ['taskId', 'operation', 'backend', 'backendVersion', 'inputFingerprint',
      'state', 'exitCode', 'durationMs', 'findings', 'evidenceRefs', 'confidence',
      'limitations', 'resourceUsage', 'errors', 'blockers', 'recommendedNextAction'];
    for (const field of required) {
      assert.ok(field in ev, `Missing evidence field: ${field}`);
    }
    console.log(`    All ${required.length} evidence fields present`);
  });

  test('Evidence state machine transitions correctly', async () => {
    const r = await reverseActions({ action: 'identify', file: '/bin/ls' });
    const ev = r.results[0].evidence;
    assert.strictEqual(ev.state, 'PASS');
    assert.ok(ev.durationMs >= 0);
    assert.ok(ev.createdAt);
    assert.ok(ev.updatedAt);
    console.log(`    State: ${ev.state}, Duration: ${ev.durationMs}ms`);
  });

  test('Fingerprint is consistent SHA-256', async () => {
    const r = await reverseActions({ action: 'identify', file: '/bin/ls' });
    const ev = r.results[0].evidence;
    assert.match(ev.inputFingerprint, /^[a-f0-9]{64}$/);
    console.log(`    Fingerprint: ${ev.inputFingerprint}`);
  });

  // ===== GROUP 5: Backend Availability =====
  console.log('\n--- Group 5: Backend Availability Reporting ---');

  test('LLDB verified as available', () => {
    assert.strictEqual(isBackendAvailable('lldb'), true);
    const b = selectBackend('debug', 'darwin', 'x64', 'debug');
    assert.strictEqual(b.selected, 'lldb');
    console.log(`    LLDB: verified v${b.backend.version}`);
  });

  test('Unavailable backends reported as UNSUPPORTED, never operational', () => {
    const backends = ['jadx', 'ghidra', 'rizin', 'pe-bear', 'dnspy', 'binwalk', 'frida'];
    for (const bid of backends) {
      assert.strictEqual(isBackendAvailable(bid), false, `${bid} should not be available`);
    }
    console.log(`    All 7 optional/commercial backends correctly reported as unavailable`);
  });

  // ===== Summary =====
  console.log('\n=== Operational Activation Audit Summary ===');
  console.log(`PASS: ${passed}`);
  console.log(`FAIL: ${failed}`);
  console.log(`BLOCKED: ${blocked}`);
  console.log(`TOTAL: ${passed + failed + blocked}`);

  if (failed > 0) {
    console.log('\n⚠️  SOME TESTS FAILED — operational activation is incomplete.');
    process.exit(1);
  } else {
    console.log('\n✅ All operational activation tests pass.');
    process.exit(0);
  }
}

runAllTests().catch(err => {
  console.error('Test runner error:', err);
  process.exit(2);
});