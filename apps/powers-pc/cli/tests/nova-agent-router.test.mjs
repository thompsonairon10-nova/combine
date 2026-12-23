import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync, writeFileSync, readFileSync, unlinkSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

// Isolated store: must be set BEFORE the module graph loads (nova-mind
// captures NOVA_LINK_HOME at import time).
const HOME = mkdtempSync(join(tmpdir(), 'nova-agent-router-test-'));
process.env.NOVA_LINK_HOME = HOME;
process.env.NOVA_INFER_LOCK = join(HOME, 'nova-infer.lock');

const { route, handoff, availability, inferLockStatus, NovaAgentRouter } = await import('../nova-agent-router.mjs');
const LOCK = process.env.NOVA_INFER_LOCK; // isolated per-test lock path

test('routing: routine → agent, core kinds/complexity/low-confidence → core', () => {
  assert.equal(route({ kind: 'routine' }).tier, 'agent');
  assert.equal(route({ kind: 'tool-call' }).tier, 'agent');
  assert.equal(route({ kind: 'debugging' }).tier, 'core');
  assert.equal(route({ kind: 'coding' }).tier, 'core');
  assert.equal(route({ kind: 'routine', complexity: 'high' }).tier, 'core');
  assert.equal(route({ kind: 'routine', confidence: 0.4 }).tier, 'core');
  assert.match(route({ kind: 'routine', confidence: 0.4 }).reason, /confidence/);
});

test('routing: owner-forced tier wins; audio refused as unprovisioned', () => {
  assert.equal(route({ kind: 'coding', forced: 'agent' }).tier, 'agent');
  assert.equal(route({ forced: 'audio' }).ok, false);
  assert.match(route({ forced: 'audio' }).error, /not provisioned/);
});

test('handoff: validates tiers, records provenance into shared memory', () => {
  assert.equal(handoff({ from: 'agent', to: 'agent' }).ok, false);
  assert.equal(handoff({ from: 'agent', to: 'audio' }).ok, false);
  const r = handoff({ taskId: 'task-x', from: 'agent', to: 'core', reason: 'low confidence', state: { note: 'mid-task' } });
  assert.equal(r.ok, true);
  assert.equal(r.handoff.from, 'agent');
  assert.equal(r.handoff.to, 'core');
  assert.equal(r.handoff.state.note, 'mid-task');
  const facts = JSON.parse(readFileSync(join(HOME, 'memory', 'facts.json'), 'utf8'));
  assert.ok(Object.keys(facts).some(k => k.startsWith('handoff:')), 'handoff fact recorded');
});

test('availability: core busy when the exclusive inference lock is alive', () => {
  const lock = LOCK;
  const backup = (() => { try { return readFileSync(lock, 'utf8'); } catch { return null; } })();
  try {
    writeFileSync(lock, String(process.pid), 'utf8'); // our pid is alive → held
    const a = availability();
    assert.equal(a.core.busy, true);
    assert.equal(a.core.lockedBy, process.pid);
    assert.equal(a.agent.ready, false, 'agent checkpoint not downloaded yet → not ready');
    assert.equal(a.audio.ready, false);
    writeFileSync(lock, '999999999', 'utf8'); // dead owner → stale
    assert.equal(inferLockStatus().held, false);
    assert.equal(availability().core.busy, false);
  } finally {
    if (backup === null) { try { unlinkSync(lock); } catch {} } else { writeFileSync(lock, backup, 'utf8'); }
  }
});

test('tier registry reflects the fleet decision, no fabrication', () => {
  assert.match(NovaAgentRouter.TIERS.core.model, /Qwen3-Coder-Next/);
  assert.match(NovaAgentRouter.TIERS.agent.status, /pending-download|registered/);
  assert.equal(NovaAgentRouter.TIERS.audio.status, 'future');
});
