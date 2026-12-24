import test from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';

test('fancy Mac boot uses the Nova Powers terminal identity', async () => {
  const moduleUrl = new URL('../nova-powers.mjs', import.meta.url).href;
  const child = spawn(process.execPath, ['--input-type=module', '-e', `
    process.stdout.isTTY = true;
    process.stdout.columns = 110;
    const { printNovaPowersBoot, statusBarText } = await import(${JSON.stringify(moduleUrl)});
    printNovaPowersBoot();
    console.log(statusBarText({ model: 'demo-model', elapsedSecs: 75, health: {} }));
  `], {
    env: { ...process.env, NOVA_POWERS_CLASSIC: '', NO_COLOR: '' },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let output = '';
  let stderr = '';
  child.stdout.setEncoding('utf8').on('data', chunk => { output += chunk; });
  child.stderr.setEncoding('utf8').on('data', chunk => { stderr += chunk; });
  const exitCode = await new Promise((resolve, reject) => {
    child.once('error', reject);
    child.once('close', resolve);
  });
  assert.equal(exitCode, 0, stderr);
  const plain = output.replace(/\x1b\[[0-9;]*m/g, '');
  assert.match(plain, /NOVA POWERS - AI Agent Framework/);
  assert.match(plain, /Nova Powers/);
  assert.match(plain, /tools · toolsets:/);
  assert.match(plain, /provider: (openrouter|local)/);
  assert.match(plain, /Welcome to Nova Powers/);
  assert.match(plain, /type to redirect this turn/);
  assert.match(plain, /◆ demo-model · -- · 1m · /);
  assert.doesNotMatch(plain, /hermes/i);
  assert.doesNotMatch(plain, /yolo/i);
});
