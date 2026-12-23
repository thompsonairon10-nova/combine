#!/usr/bin/env node
/**
 * NOVA-REVERSE-ENGINE · Backend Availability Tests
 *
 * TDD: These tests verify the backend discovery and license verification
 * module. They assert accurate status reporting - never reporting an
 * unavailable backend as operational.
 */
import assert from 'node:assert';
import {
  discoverBackends,
  getBackend,
  isBackendAvailable,
  discoverBackendsSummary,
} from '../../tools/reverse-backend-verify.mjs';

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
  console.log(`\nBackend availability tests: ${passed} passed, ${failed} failed`);
  process.exit(failed > 0 ? 1 : 0);
}

// ---- Test suite ----

test('discoverBackends returns an array of backend records', () => {
  const backends = discoverBackends();
  assert.ok(Array.isArray(backends), 'should return an array');
  assert.ok(backends.length > 0, 'should return at least one backend');
  for (const b of backends) {
    assert.ok(b.id, 'each backend should have an id');
    assert.ok(b.label, 'each backend should have a label');
    assert.ok(['installed', 'verified', 'unavailable', 'unsupported', 'license-required'].includes(b.status),
      `backend ${b.id} has invalid status: ${b.status}`);
    assert.strictEqual(typeof b.installed, 'boolean', 'installed should be boolean');
    assert.strictEqual(typeof b.verified, 'boolean', 'verified should be boolean');
    assert.strictEqual(typeof b.licenseRequired, 'boolean', 'licenseRequired should be boolean');
    assert.strictEqual(typeof b.platformSupported, 'boolean', 'platformSupported should be boolean');
    assert.ok(Array.isArray(b.platforms), 'platforms should be an array');
  }
});

test('unavailable backends are never reported as verified', () => {
  const backends = discoverBackends();
  for (const b of backends) {
    if (b.status === 'unavailable' || b.status === 'unsupported' || b.status === 'license-required') {
      assert.strictEqual(b.verified, false, `${b.id} should not be verified when status is ${b.status}`);
      assert.strictEqual(b.installed, false, `${b.id} should not be installed when status is ${b.status}`);
    }
  }
});

test('verified backends have a version string', () => {
  const backends = discoverBackends();
  for (const b of backends) {
    if (b.status === 'verified') {
      assert.ok(b.version, `verified backend ${b.id} should have a version`);
      assert.match(b.version, /\d+\.\d/, `version ${b.version} should match semver pattern`);
    }
  }
});

test('getBackend returns the correct backend by id', () => {
  const lldb = getBackend('lldb');
  assert.ok(lldb, 'lldb backend should exist in catalog');
  if (lldb.installed) {
    assert.strictEqual(lldb.id, 'lldb');
    assert.strictEqual(lldb.label, 'LLDB');
  }
});

test('getBackend returns undefined for unknown id', () => {
  assert.strictEqual(getBackend('nonexistent-backend'), undefined);
});

test('isBackendAvailable returns true only for verified backends', () => {
  const backends = discoverBackends();
  for (const b of backends) {
    const available = isBackendAvailable(b.id);
    if (b.status === 'verified') {
      assert.strictEqual(available, true, `${b.id} should be available when verified`);
    } else {
      assert.strictEqual(available, false, `${b.id} should not be available when status is ${b.status}`);
    }
  }
});

test('discoverBackendsSummary returns accurate counts', () => {
  const summary = discoverBackendsSummary();
  assert.ok(typeof summary.total === 'number' && summary.total > 0);
  assert.ok(typeof summary.verified === 'number');
  assert.ok(typeof summary.installed === 'number');
  assert.ok(typeof summary.unavailable === 'number');
  assert.ok(typeof summary.unsupported === 'number');
  assert.ok(typeof summary.licenseRequired === 'number');
  assert.strictEqual(
    summary.verified + summary.installed + summary.unavailable + summary.unsupported + summary.licenseRequired,
    summary.total,
    'status counts should sum to total'
  );
  assert.ok(Array.isArray(summary.backends));
});

test('x64dbg metadata: free/open-source, not license-required', () => {
  const backends = discoverBackends();
  const x64dbg = backends.find(b => b.id === 'x64dbg');
  if (x64dbg) {
    assert.strictEqual(x64dbg.free, true, 'x64dbg is free and open-source (GPLv3)');
    assert.strictEqual(x64dbg.licenseRequired, false, 'x64dbg must not be reported license-required');
  }
});

test('platform support is correctly evaluated', () => {
  const backends = discoverBackends();
  for (const b of backends) {
    const current = process.platform;
    if (!b.platforms.includes(current) && !b.platforms.includes('all')) {
      assert.strictEqual(b.platformSupported, false, `${b.id} should not support ${current}`);
    }
  }
});

report();