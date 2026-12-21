import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, writeFileSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

// Isolated HOME so the collective ledger and transaction store stay out of the real store.
const home = mkdtempSync(join(tmpdir(), 'collective-rollback-'));
process.env.HOME = home;
const mod = await import('../nova-powers.mjs');
const ex = (act) => mod.executeAction(act, async () => '', false, undefined, 0);

test('failed collective verify auto-rolls back the claim-time snapshot (default), opt-out respected', async () => {
  try {
    const f = join(home, 'work.txt');
    writeFileSync(f, 'original');
    const snap = await ex({ tool: 'transaction', action: 'snapshot', files: [f], label: 'rollback-default-test' });
    assert.equal(snap.ok, true, JSON.stringify(snap));
    assert.equal((await ex({ tool: 'collective', action: 'create', conversation: 'rb', objective: 'rollback default', taskId: 'rb-default' })).ok, true);
    assert.equal((await ex({ tool: 'collective', action: 'claim', taskId: 'rb-default', agent: 'powers', method: 'm1', transactionId: snap.id })).ok, true);
    writeFileSync(f, 'tampered');
    assert.equal((await ex({ tool: 'collective', action: 'submit', taskId: 'rb-default', agent: 'powers', result: 'changed' })).ok, true);
    const v = await ex({ tool: 'collective', action: 'verify', taskId: 'rb-default', reviewer: 'controller', passed: false, evidence: 'regression failed' });
    assert.equal(v.ok, false);
    assert.equal(v.task.state, 'blocked');
    assert.equal(v.rollback?.ok, true, JSON.stringify(v.rollback));
    assert.equal(readFileSync(f, 'utf8'), 'original', 'failed verification restores the snapshot by default');

    // Explicit opt-out leaves the file untouched.
    writeFileSync(f, 'second');
    const snap2 = await ex({ tool: 'transaction', action: 'snapshot', files: [f], label: 'rollback-opt-out-test' });
    await ex({ tool: 'collective', action: 'create', conversation: 'rb', objective: 'rollback opt out', taskId: 'rb-optout' });
    await ex({ tool: 'collective', action: 'claim', taskId: 'rb-optout', agent: 'powers', method: 'm1', transactionId: snap2.id });
    writeFileSync(f, 'keep-me');
    await ex({ tool: 'collective', action: 'submit', taskId: 'rb-optout', agent: 'powers', result: 'changed' });
    const v2 = await ex({ tool: 'collective', action: 'verify', taskId: 'rb-optout', reviewer: 'controller', passed: false, evidence: 'failed', rollback: false });
    assert.equal(v2.rollback, null);
    assert.equal(readFileSync(f, 'utf8'), 'keep-me');
  } finally { rmSync(home, { recursive: true, force: true }); }
});

test('capability discovery lists Antigravity and Hermes with honest fields', async () => {
  const { NovaCapabilities } = await import('../nova-capabilities.mjs');
  // Discovery must work even when the host has no Antigravity installation.
  const bin = mkdtempSync(join(tmpdir(), 'nova-discovery-'));
  const originalPath = process.env.PATH;
  let list;
  try {
    writeFileSync(join(bin, 'agy'), '#!/bin/sh\nexit 1\n', { mode: 0o700 });
    process.env.PATH = bin;
    list = NovaCapabilities.discoverAssistants({ probeVersions: false });
  } finally {
    if (originalPath === undefined) delete process.env.PATH;
    else process.env.PATH = originalPath;
    rmSync(bin, { recursive: true, force: true });
  }
  const names = list.map(a => a.name);
  assert.ok(names.includes('antigravity'), `names: ${names}`);
  assert.ok(names.includes('hermes'), `names: ${names}`);
  for (const a of list) {
    assert.equal(typeof a.installed, 'boolean');
    assert.equal(typeof a.verified, 'boolean');
    assert.ok(a.interface === null || typeof a.interface === 'string');
  }
  const ag = list.find(a => a.name === 'antigravity');
  assert.equal(ag.path, join(bin, 'agy'));
  assert.equal(ag.installed, true);
  const args = NovaCapabilities.buildAssistantArgs('hermes', 'hello');
  assert.deepEqual(args, ['chat', '-q', 'hello', '--oneshot']);
  const aggArgs = NovaCapabilities.buildAssistantArgs('antigravity', 'hello');
  assert.deepEqual(aggArgs, ['--print', 'hello', '--output-format', 'json']);
});
