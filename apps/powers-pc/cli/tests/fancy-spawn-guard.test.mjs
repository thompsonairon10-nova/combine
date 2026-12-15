import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const source = readFileSync(new URL('../nova-powers-ui/fancy-server.mjs', import.meta.url), 'utf8');
const start = source.indexOf('  try {\n    const response = await fetch(`http://127.0.0.1:');
const listen = source.indexOf('  await new Promise((resolve, reject) => { server.once', start);
assert.ok(start >= 0 && listen > start, 'status probe must precede listen');
const AsyncFunction = Object.getPrototypeOf(async function () {}).constructor;
const probe = new AsyncFunction('port', 'fetch', 'AbortSignal', source.slice(start, listen) + '\nreturn null;');

test('reuse an existing healthy UI', async () => {
  const result = await probe(17660, async () => ({ ok: true, json: async () => ({ ok: true }) }), AbortSignal);
  assert.equal(result.server, null);
  assert.equal(result.url, 'http://127.0.0.1:17660/');
});

test('allow startup when status is unhealthy', async () => {
  assert.equal(await probe(17660, async () => ({ ok: false }), AbortSignal), null);
});

test('allow startup when the probe fails', async () => {
  assert.equal(await probe(17660, async () => { throw Error('offline'); }, AbortSignal), null);
});
