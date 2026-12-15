import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { validateTerminalModel, readTerminalModelSelection, writeTerminalModelSelection, planStepText } from '../nova-terminal-model.mjs';

test('model selection validates input and survives a local read', () => {
  const dir = mkdtempSync(join(tmpdir(), 'nova-model-test-'));
  try {
    assert.equal(readTerminalModelSelection(dir), null);
    assert.equal(validateTerminalModel('openrouter', 'bad\ncommand'), null);
    assert.equal(validateTerminalModel('unknown', 'model'), null);
    const a = writeTerminalModelSelection(dir, 'openrouter', 'example/model:free');
    assert.deepEqual(readTerminalModelSelection(dir), a);
    const b = writeTerminalModelSelection(dir, 'local', '');
    assert.notEqual(a.revision, b.revision);
    assert.deepEqual(readTerminalModelSelection(dir), b);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test('plan steps render readable text without object coercion', () => {
  assert.equal(planStepText('Run tests'), 'Run tests');
  assert.equal(planStepText({ title: 'Verify' }), 'Verify');
  assert.equal(planStepText({ text: 'Build' }), 'Build');
  assert.equal(planStepText({ text: {} }, 2), 'Step 3 (details unavailable)');
  assert.equal(planStepText('[object Object]', 0), 'Step 1 (details unavailable)');
});
