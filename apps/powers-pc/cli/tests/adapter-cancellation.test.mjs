import test from 'node:test';
import assert from 'node:assert/strict';
import { hermesAction } from '../cli/nova-hermes.mjs';
import { antigravityAction } from '../cli/nova-antigravity.mjs';
import { codexAction } from '../cli/nova-codex.mjs';
import { opencodeAction } from '../cli/nova-opencode.mjs';
import { NovaCapabilities } from '../nova-capabilities.mjs';

function abortedSignal() {
  const c = new AbortController();
  c.abort(new Error('test cancel'));
  return c.signal;
}

test('adapters acknowledge cancellation without spawning (pre-aborted signal)', async () => {
  const signal = abortedSignal();
  for (const [name, fn] of [
    ['hermes', hermesAction],
    ['antigravity', antigravityAction],
    ['codex', codexAction],
    ['opencode', opencodeAction],
  ]) {
    const r = await fn({ action: 'ask', prompt: 'hello' }, { signal });
    assert.equal(r.ok, false, name);
    assert.equal(r.cancelled, true, `${name} must acknowledge cancellation: ${JSON.stringify(r).slice(0, 200)}`);
    assert.equal(r.error, 'cancelled', name);
  }
});

test('capability runner acknowledges cancellation (pre-aborted signal)', async () => {
  const r = await NovaCapabilities.runAssistant('codex', 'hello', { signal: abortedSignal(), timeoutMs: 5000 });
  assert.equal(r.ok, false);
  assert.equal(r.cancelled, true);
});
