import test from 'node:test';
import assert from 'node:assert/strict';
import { previewSource } from '../nova-sandbox.mjs';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';

test('syntax checks do not execute candidate code', () => {
  assert.equal(previewSource('throw new Error("not executed");').ok, true);
  assert.equal(previewSource('export const = ;').ok, false);
});
test('functional tests run in the macOS sandbox', { skip: process.platform !== 'darwin' }, () => {
  const source = 'export const value = 42;';
  const testSource = "import { value } from './candidate.mjs'; import assert from 'node:assert/strict'; assert.equal(value, 42);";
  assert.deepEqual(previewSource(source, testSource).checks, ['syntax', 'isolated functional test']);
  assert.equal(previewSource(source, testSource.replace('42', '43')).ok, false);
});

test('functional sandbox denies writes outside its workspace and reads of home files', { skip: process.platform !== 'darwin' }, () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'nova-boundary-test-'));
  try {
    const outside = path.join(dir, 'outside');
    const homeFile = new URL('../nova-sandbox.mjs', import.meta.url).pathname;
    const script = `import fs from 'node:fs'; import assert from 'node:assert/strict';
      assert.throws(() => fs.writeFileSync(${JSON.stringify(outside)}, 'test'));
      assert.throws(() => fs.readFileSync(${JSON.stringify(homeFile)}));`;
    assert.equal(previewSource('export const n=1;', script).ok, true);
    assert.equal(fs.existsSync(outside), false);
  } finally { fs.rmSync(dir, { recursive: true, force: true }); }
});
