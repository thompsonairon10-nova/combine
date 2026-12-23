import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { applySharedModelCommand, parseSharedModelCommand, validateTerminalModel, readTerminalModelSelection, writeTerminalModelSelection, planStepText, isPlanStepPlaceholder } from '../nova-terminal-model.mjs';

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

test('plan steps extract readable text from worker-record shapes', () => {
  assert.equal(planStepText({ text: { title: 'Build the APK' } }), 'Build the APK');
  assert.equal(planStepText({ type: 'terminal', detail: 'bash', progress: 'Building the project.', target: 'build' }), 'Building the project.');
  assert.equal(planStepText({ target: 'README.md', details: { path: '~/NovaCLI/README.md' } }), 'README.md');
  assert.equal(planStepText({ description: 'Run contract tests' }), 'Run contract tests');
  assert.equal(planStepText({ name: 'Verify signer' }), 'Verify signer');
  assert.equal(planStepText([{ progress: 'Second item text' }]), 'Second item text');
});

test('persisted placeholder step text is recognized as synthetic', () => {
  assert.equal(isPlanStepPlaceholder('Step 2 (details unavailable)'), true);
  assert.equal(isPlanStepPlaceholder('Step 12 (details unavailable)'), true);
  assert.equal(isPlanStepPlaceholder('Build the APK'), false);
  assert.equal(isPlanStepPlaceholder(''), false);
  assert.equal(isPlanStepPlaceholder(null), false);
});

test('explicit phone tab model switches resolve to the shared selection', () => {
  assert.deepEqual(parseSharedModelCommand('/openrouter z-ai/glm-5.3-flash'), { provider: 'openrouter', model: 'z-ai/glm-5.3-flash' });
  assert.deepEqual(parseSharedModelCommand('/local'), { provider: 'local', model: '' });
  assert.deepEqual(parseSharedModelCommand('/or free'), { provider: 'openrouter', model: 'openrouter/free' });
  for (const line of ['/models', '/openrouter', 'hello', '/openrouter bad;command']) assert.equal(parseSharedModelCommand(line), null);
});

test('phone Powers model commands update the shared selection only when valid', () => {
  const dir = mkdtempSync(join(tmpdir(), 'nova-shared-model-test-'));
  try {
    const selected = applySharedModelCommand(dir, '/openrouter z-ai/glm-5.3-flash');
    assert.deepEqual(readTerminalModelSelection(dir), selected);
    assert.equal(selected.model, 'z-ai/glm-5.3-flash');
    assert.equal(applySharedModelCommand(dir, '/models'), null);
    const unchanged = readTerminalModelSelection(dir);
    assert.deepEqual(unchanged, selected);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});
