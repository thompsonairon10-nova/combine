import test from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { createServer } from 'node:http';
import { mkdtempSync, mkdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

test('live thinking redraw stays fixed while streamed response text is shown only in the answer', async () => {
  const store = mkdtempSync(join(tmpdir(), 'nova-thinking-indicator-'));
  const originalEnv = {
    NOVA_LINK_HOME: process.env.NOVA_LINK_HOME,
    NOVA_STORE: process.env.NOVA_STORE,
    NOVA_LOCAL_MODEL_URL: process.env.NOVA_LOCAL_MODEL_URL,
    NOVA_TERMINAL_MIRROR: process.env.NOVA_TERMINAL_MIRROR,
  };
  const streamed = ['The', ' streamed', ' answer must', ' not appear', ' in the thinking line.'];
  const server = createServer((_req, res) => {
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    let index = 0;
    const sendNext = () => {
      if (index === streamed.length) {
        res.end('data: [DONE]\n\n');
        return;
      }
      res.write(`data: ${JSON.stringify({ choices: [{ delta: { content: streamed[index++] } }] })}\n\n`);
      setTimeout(sendNext, 110);
    };
    sendNext();
  });

  try {
    mkdirSync(store, { recursive: true });
    writeFileSync(join(store, 'config.json'), JSON.stringify({ UseLocalModel: true, LocalModel: 'test-model' }));
    process.env.NOVA_LINK_HOME = store;
    process.env.NOVA_STORE = store;
    process.env.NOVA_TERMINAL_MIRROR = '0';
    await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
    process.env.NOVA_LOCAL_MODEL_URL = `http://127.0.0.1:${server.address().port}/v1`;

    const moduleUrl = new URL('../nova-powers.mjs', import.meta.url).href;
    const child = spawn(process.execPath, ['--input-type=module', '-e', `
      process.stdout.isTTY = true;
      process.stdout.write('You › Owner message stays separate.\\r\\n');
      const { handleInput } = await import(${JSON.stringify(moduleUrl)});
      await handleInput('Say a short sentence.');
    `], {
      env: { ...process.env, NOVA_LINK_HOME: store, NOVA_STORE: store, NOVA_TERMINAL_MIRROR: '0', NOVA_LOCAL_MODEL_URL: process.env.NOVA_LOCAL_MODEL_URL, NOVA_POWERS_CLASSIC: '', NO_COLOR: '' },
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

    const redraws = output.split('\r').map(line => line.replace(/\x1b\[[0-9;]*[A-Za-z]/g, ''))
      .filter(line => line.replace(/^\n+/, '').startsWith('(⊙_⊙) '));
    assert.ok(redraws.length > 1, 'expected multiple live thinking redraws during streaming');
    assert.ok(redraws.every(line => /\(⊙_⊙\) musing\.\.\. · [0-9]+s/.test(line)),
      `thinking redraws must keep the fixed musing label instead of response text: ${JSON.stringify(redraws)}`);
    assert.ok(output.includes('musing...') && output.includes('type to redirect this turn') && output.includes('\x1b[3A'),
      'live thinking redraws must move back up to the same three rows instead of walking the status line downward');
    assert.ok(output.includes('You › Owner message stays separate.\r\n'), 'the owner message must remain intact on its own line');
    assert.ok(output.includes(streamed.join('')), 'the complete streamed response should still appear in the final answer');
  } finally {
    for (const [key, value] of Object.entries(originalEnv)) {
      if (value === undefined) delete process.env[key];
      else process.env[key] = value;
    }
    if (server.listening) await new Promise(resolve => server.close(resolve));
    rmSync(store, { recursive: true, force: true });
  }
});

test('a phone log during thinking clears the musing block before the line prints', async () => {
  const store = mkdtempSync(join(tmpdir(), 'nova-thinking-log-'));
  const originalEnv = {
    NOVA_LINK_HOME: process.env.NOVA_LINK_HOME,
    NOVA_STORE: process.env.NOVA_STORE,
    NOVA_LOCAL_MODEL_URL: process.env.NOVA_LOCAL_MODEL_URL,
    NOVA_TERMINAL_MIRROR: process.env.NOVA_TERMINAL_MIRROR,
  };
  const server = createServer((_req, res) => {
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    res.write(`data: ${JSON.stringify({ choices: [{ delta: { content: 'Ready.' } }] })}\n\n`);
    setTimeout(() => res.end('data: [DONE]\n\n'), 450);
  });

  try {
    mkdirSync(store, { recursive: true });
    writeFileSync(join(store, 'config.json'), JSON.stringify({ UseLocalModel: true, LocalModel: 'test-model' }));
    await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
    const moduleUrl = new URL('../nova-powers.mjs', import.meta.url).href;
    const child = spawn(process.execPath, ['--input-type=module', '-e', `
      process.stdout.isTTY = true;
      const { handleInput } = await import(${JSON.stringify(moduleUrl)});
      const pending = handleInput('Say ready.');
      setTimeout(() => console.log('[phone] Connected — ADB debugging: 100.80.5.3:5555'), 180);
      await pending;
    `], {
      env: {
        ...process.env,
        NOVA_LINK_HOME: store,
        NOVA_STORE: store,
        NOVA_TERMINAL_MIRROR: '0',
        NOVA_LOCAL_MODEL_URL: `http://127.0.0.1:${server.address().port}/v1`,
        NOVA_POWERS_CLASSIC: '',
        NO_COLOR: '',
      },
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
    const phoneAt = output.indexOf('[phone] Connected');
    assert.ok(phoneAt > 0, 'the phone log should print during the turn');
    const before = output.slice(0, phoneAt);
    assert.ok(before.includes('\x1b[3A\r\x1b[J'), 'the musing block must be cleared before the phone line prints');
    const after = output.slice(phoneAt);
    assert.ok(after.includes('musing...'), 'thinking should resume after the phone line');
    assert.ok(after.includes('Ready.'), 'the answer should still print after thinking ends');
  } finally {
    for (const [key, value] of Object.entries(originalEnv)) {
      if (value === undefined) delete process.env[key];
      else process.env[key] = value;
    }
    if (server.listening) await new Promise(resolve => server.close(resolve));
    rmSync(store, { recursive: true, force: true });
  }
});
