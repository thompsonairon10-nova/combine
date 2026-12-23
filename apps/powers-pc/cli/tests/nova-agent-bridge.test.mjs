import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const HOME = mkdtempSync(join(tmpdir(), 'nova-agent-bridge-test-'));
process.env.NOVA_LINK_HOME = HOME;
// ISOLATION: dedicated lock path, set BEFORE any module import (the lock
// module captures the path at load time).
const LOCK_HOME = mkdtempSync(join(tmpdir(), 'nova-agent-bridge-lock-'));
process.env.NOVA_INFER_LOCK = join(LOCK_HOME, 'nova-infer.lock');

const { agentTool } = await import('../nova-agent-bridge.mjs');
const { TASKS_FILE } = await import('../nova-agent-tasks.mjs');
const { heavyPids } = await import('../nova-workload-lock.mjs');
const readTasks = () => JSON.parse(readFileSync(TASKS_FILE, 'utf8'));

test('agent tool: status + routing over the bridge', () => {
  const s = agentTool({ action: 'status' });
  assert.equal(s.ok, true);
  assert.ok(s.tiers.core && s.tiers.agent && s.tiers.audio);
  assert.equal(s.lock.held !== undefined, true, 'lock status included');
  const r = agentTool({ action: 'route', kind: 'debugging' });
  assert.equal(r.tier, 'core');
  const a = agentTool({ action: 'route', kind: 'routine' });
  assert.equal(a.tier, 'agent');
});

test('agent tool: task lifecycle through the CLI surface', () => {
  const created = agentTool({ action: 'task-create', objective: 'Ship the agent bridge.\nVerify the phone mirror.' });
  assert.equal(created.ok, true);
  const id = created.task.id;
  assert.ok(agentTool({ action: 'task-checkpoint', taskId: id, note: 'mid' }).ok);
  const st = agentTool({ action: 'task-state', taskId: id });
  assert.equal(st.ok, true);
  assert.ok(st.hash);
  // completion without evidence is REFUSED (false-verification gate)
  const bad = agentTool({ action: 'task-complete', taskId: id, subtaskId: 'st-1', result: 'all tests passed' });
  assert.equal(bad.ok, false, 'claimed pass without evidence rejected');
  assert.match(bad.error, /without evidence/);
  const good = agentTool({ action: 'task-complete', taskId: id, subtaskId: 'st-1', result: 'done', evidence: 'node --test: 12/12 pass, exit 0' });
  assert.equal(good.ok, true);
  // resume with the verified hash succeeds; with a wrong hash it refuses
  const snap = agentTool({ action: 'task-state', taskId: id });
  const resumed = agentTool({ action: 'task-resume', taskId: id, expectHash: snap.hash });
  assert.equal(resumed.ok, true, `hash-verified resume: ${resumed.summary || resumed.error}`);
  const drift = agentTool({ action: 'task-resume', taskId: id, expectHash: 'deadbeef' });
  assert.equal(drift.ok, false);
  assert.match(drift.error, /hash mismatch/);
});

test('agent tool: two-failure rule escalates, four failures block with exact cause', () => {
  const t = agentTool({ action: 'task-create', objective: 'Repair the flaky parser step.\nThen re-verify.' });
  const id = t.task.id;
  agentTool({ action: 'task-fail', taskId: id, subtaskId: 'st-1', note: 'attempt 1: regex mis-parse' });
  const one = agentTool({ action: 'task-recover', taskId: id, subtaskId: 'st-1' });
  assert.equal(one.action, 'continue');
  agentTool({ action: 'task-fail', taskId: id, subtaskId: 'st-1', note: 'attempt 2: same failure' });
  const two = agentTool({ action: 'task-recover', taskId: id, subtaskId: 'st-1' });
  assert.equal(two.action, 'escalate', 'two failures → switch method / escalate to core');
  assert.equal(two.escalation?.handoff?.ok, true, 'escalation recorded a structured handoff');
  agentTool({ action: 'task-fail', taskId: id, subtaskId: 'st-1', note: 'attempt 3' });
  agentTool({ action: 'task-fail', taskId: id, subtaskId: 'st-1', note: 'attempt 4: core also failed' });
  const four = agentTool({ action: 'task-recover', taskId: id, subtaskId: 'st-1' });
  assert.equal(four.action, 'block');
  assert.match(four.blocker, /failed 4 attempts/);
  assert.match(four.blocker, /core also failed/, 'exact blocker reported');
});

test('agent tool: cancellation recorded and visible on resume', () => {
  const t = agentTool({ action: 'task-create', objective: 'Step one.\nStep two.\nStep three.' });
  const id = t.task.id;
  const c = agentTool({ action: 'task-cancel', taskId: id, subtaskId: 'st-2', reason: 'owner STOP' });
  assert.equal(c.ok, true);
  const r = agentTool({ action: 'task-resume', taskId: id });
  assert.equal(r.resumeAt, 'st-1', 'resume skips to first pending, cancelled subtask not scheduled');
  const raw = readTasks().find(x => x.id === id);
  assert.equal(raw.subtasks.find(s => s.id === 'st-2').status, 'cancelled');
  const whole = agentTool({ action: 'task-cancel', taskId: id, reason: 'owner STOP' });
  assert.equal(whole.ok, true);
  assert.equal(agentTool({ action: 'task-list', status: 'cancelled' }).tasks.some(x => x.id === id), true);
});

test('agent tool: atomic lock acquisition through the bridge surface', () => {
  const { unlinkSync, writeFileSync, readFileSync, existsSync } = fsMod;
  const LOCK = process.env.NOVA_INFER_LOCK;
  // Never fight a real heavy workload (Core evals): assert refusal only.
  const heavy = heavyPids();
  if (heavy.length) {
    const s = agentTool({ action: 'lock-status' });
    assert.equal(s.ok, true, 'lock status readable while evals run');
    const probe = agentTool({ action: 'lock-acquire', what: 'bridge-probe', needMib: 0, timeoutS: 0 });
    assert.equal(probe.ok, false, 'acquire refused while heavy workload runs');
    assert.match(probe.reason, /heavy workload already running/);
    return;
  }
  // wait out any OTHER test file's synthetic heavy-pattern process
  const start = Date.now();
  while (heavyPids().length && Date.now() - start < 10000) {
    Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 150);
  }
  try {
    try { unlinkSync(LOCK); } catch {}
    const a = agentTool({ action: 'lock-acquire', what: 'bridge-test', needMib: 0 });
    assert.equal(a.ok, true);
    const payload = JSON.parse(readFileSync(LOCK, 'utf8'));
    assert.equal(payload.pid, process.pid, 'acquire writes the Python-format payload');
    // Same-process second claim: per workload_lock.py semantics an owner
    // that is alive but NOT heavy is stale-recovered. Exclusive refusal
    // against a LIVE heavy process is covered in nova-workload-lock.test.mjs.
    const b = agentTool({ action: 'lock-acquire', what: 'bridge-test-2', needMib: 0, timeoutS: 0 });
    assert.equal(b.ok, true, 'alive-but-not-heavy owner recovered (Python semantics)');
    assert.match(agentTool({ action: 'lock-status' }).lock.what, /bridge-test-2/);
    assert.equal(agentTool({ action: 'lock-release' }).ok, true);
    assert.equal(existsSync(LOCK), false);
  } finally {
    try { unlinkSync(LOCK); } catch {}
  }
});

import * as fsMod from 'node:fs';

test('unknown agent action fails with the action list', () => {
  const r = agentTool({ action: 'nope' });
  assert.equal(r.ok, false);
  assert.match(r.error, /Unsupported agent action/);
});
