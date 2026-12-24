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
      env: { ...process.env, NOVA_LINK_HOME: store, NOVA_STORE: store, NOVA_TERMINAL_MIRROR: '0', NOVA_LOCAL_MODEL_URL: process.env.NOVA_LOCAL_MODEL_URL },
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

    const redraws = output.split('\r').map(line => line.replace(/\x1b\[[0-9;]*m/g, ''))
      .filter(line => /^(?:⠋|⠙|⠹|⠸|⠼|⠴|⠦|⠧|⠇|⠏) /.test(line));
    assert.ok(redraws.length > 1, 'expected multiple live spinner redraws during streaming');
    assert.ok(redraws.every(line => /(?:⠋|⠙|⠹|⠸|⠼|⠴|⠦|⠧|⠇|⠏) Thinking… [0-9]+\.[0-9]s\x1b\[K/.test(line)),
      `spinner redraws must keep the fixed Thinking… label instead of response text: ${JSON.stringify(redraws)}`);
    assert.ok(output.includes('Thinking…') && output.includes('\x1b[s\x1b[1A\r') && output.includes('\x1b[u'),
      'live spinner redraws must use their reserved row and restore the cursor to the separate message/input lane');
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
