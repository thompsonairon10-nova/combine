#!/usr/bin/env node
/**
 * NOVA-REVERSE-ENGINE · Backend Selection Tests
 *
 * Tests deterministic backend selection, compatibility checks, and
 * verified fallback behavior.
 */
import assert from 'node:assert';
import {
  selectBackend,
  checkCompatibility,
  detectFileType,
  getBackendStatus,
} from '../../apps/powers-pc/cli/nova-reverse-selection.mjs';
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
  console.log(`\nBackend selection tests: ${passed} passed, ${failed} failed`);
  process.exit(failed > 0 ? 1 : 0);
}

// ---- Test suite ----

test('detectFileType identifies .apk files', () => {
  assert.strictEqual(detectFileType('/path/to/app.apk'), 'apk');
});

test('detectFileType identifies Windows PE files', () => {
  assert.strictEqual(detectFileType('/path/to/program.exe'), 'windows-pe');
  assert.strictEqual(detectFileType('/path/to/library.dll'), 'windows-pe');
});

test('detectFileType identifies native executables by extension', () => {
  assert.strictEqual(detectFileType('/path/to/lib.so'), 'executable');
  assert.strictEqual(detectFileType('/path/to/lib.dylib'), 'executable');
  assert.strictEqual(detectFileType('/path/to/program.elf'), 'executable');
});

test('detectFileType returns unknown for extensionless files', () => {
  assert.strictEqual(detectFileType('/path/to/program'), 'unknown');
});

test('detectFileType identifies unknown files', () => {
  assert.strictEqual(detectFileType('/path/to/readme.txt'), 'unknown');
  assert.strictEqual(detectFileType('/path/to/data'), 'unknown');
});

test('selectBackend returns UNSUPPORTED only when no backend available', () => {
  const result = selectBackend('apk', 'darwin', 'x64', 'apk');
  if (isBackendAvailable('jadx')) {
    assert.strictEqual(result.selected, 'jadx');
    assert.strictEqual(result.state, 'RUNNING');
  } else {
    assert.strictEqual(result.selected, null);
    assert.strictEqual(result.state, 'UNSUPPORTED');
  }
});

test('selectBackend selects available backend for supported operation', () => {
  // LLDB is verified on this system. For 'debug' operation, LLDB is primary.
  const result = selectBackend('debug', 'darwin', 'x64', 'debug');
  assert.strictEqual(result.selected, 'lldb');
  assert.strictEqual(result.state, 'RUNNING');
  assert.ok(result.backend);
  assert.strictEqual(result.backend.id, 'lldb');
  assert.ok(result.reason.includes('LLDB'));
});

test('selectBackend falls back through available alternatives', () => {
  // For 'debug', LLDB is primary. If unavailable, GDB then Frida.
  const result = selectBackend('debug', 'darwin', 'x64', 'debug');
  assert.ok(result.alternatives.length > 0);
  const lldbAlt = result.alternatives.find(a => a.id === 'lldb');
  assert.ok(lldbAlt, 'LLDB should appear in alternatives');
});

test('selectBackend never returns unavailable backend as selected', () => {
  const result = selectBackend('apk', 'darwin', 'x64', 'apk');
  if (result.selected) {
    assert.strictEqual(isBackendAvailable(result.selected), true, `${result.selected} selected but not available`);
  }
});

test('checkCompatibility returns true for verified compatible backend', () => {
  // LLDB supports debug operation
  const result = checkCompatibility('lldb', 'debug', 'debug');
  assert.strictEqual(result.compatible, true);
});

test('checkCompatibility reflects actual backend availability', () => {
  const result = checkCompatibility('ghidra', 'executable', 'disassemble');
  if (isBackendAvailable('ghidra')) {
    assert.strictEqual(result.compatible, true);
  } else {
    assert.strictEqual(result.compatible, false);
    assert.ok(result.reason.includes('not available'));
  }
});

test('checkCompatibility returns false for unsupported operation', () => {
  // LLDB doesn't support 'apk' operation
  const result = checkCompatibility('lldb', 'apk', 'apk');
  assert.strictEqual(result.compatible, false);
});

test('checkCompatibility returns false for unknown backend', () => {
  const result = checkCompatibility('nonexistent', 'executable', 'inspect');
  assert.strictEqual(result.compatible, false);
  assert.ok(result.reason.includes('Unknown backend'));
});

test('getBackendStatus returns accurate status', () => {
  const lldb = getBackendStatus('lldb');
  assert.ok(lldb, 'LLDB status should exist');
  assert.strictEqual(lldb.id, 'lldb');
  assert.strictEqual(lldb.status, 'verified');
  assert.ok(lldb.version);

  const unknown = getBackendStatus('nonexistent');
  assert.strictEqual(unknown, null);
});

report();