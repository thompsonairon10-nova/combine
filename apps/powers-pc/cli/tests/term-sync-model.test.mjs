import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

test('powers model commands update selection without entering runLine', async () => {
  const dir = mkdtempSync(join(tmpdir(), 'nova-term-sync-model-'));
  const prevStore = process.env.NOVA_STORE;
  const prevPort = process.env.NOVA_TERM_PORT;
  process.env.NOVA_STORE = dir;
  process.env.NOVA_TERM_PORT = String(18000 + Math.floor(Math.random() * 12000));
  const calls = [];
  let server;
  try {
    const { startNovaTermSync } = await import('../../terminal-sync/nova-term-sync.mjs');
    const started = await startNovaTermSync({
      runLine: async (line) => { calls.push(line); },
      termLinesSince: () => ({ total: 0, lines: [] }),
    });
    server = started.server;
    const token = readFileSync(join(dir, 'term-token.txt'), 'utf8').trim();
    const post = (body) => fetch(`http://127.0.0.1:${started.port}/term/input`, {
      method: 'POST',
      headers: { 'x-nova-term-token': token, 'content-type': 'application/json' },
      body: JSON.stringify(body),
    });

    let r = await post({ line: '/openrouter z-ai/glm-5.3-flash', session: 'powers' });
    assert.equal(r.status, 200);
    assert.equal(calls.length, 0);
    let sel = JSON.parse(readFileSync(join(dir, 'terminal-model-selection.json'), 'utf8'));
    assert.equal(sel.provider, 'openrouter');
    assert.equal(sel.model, 'z-ai/glm-5.3-flash');

    r = await post({ line: '/local', session: 'powers' });
    assert.equal(r.status, 200);
    assert.equal(calls.length, 0);
    sel = JSON.parse(readFileSync(join(dir, 'terminal-model-selection.json'), 'utf8'));
    assert.equal(sel.provider, 'local');

    r = await post({ line: '/openrouter bad;command', session: 'powers' });
    assert.equal(r.status, 400);
    assert.equal(calls.length, 0);

    r = await post({ line: 'hello powers', session: 'powers' });
    assert.equal(r.status, 200);
    await new Promise(resolve => setTimeout(resolve, 20));
    assert.deepEqual(calls, ['hello powers']);
  } finally {
    if (server) await new Promise(resolve => server.close(resolve));
    if (prevStore === undefined) delete process.env.NOVA_STORE; else process.env.NOVA_STORE = prevStore;
    if (prevPort === undefined) delete process.env.NOVA_TERM_PORT; else process.env.NOVA_TERM_PORT = prevPort;
    rmSync(dir, { recursive: true, force: true });
  }
});
