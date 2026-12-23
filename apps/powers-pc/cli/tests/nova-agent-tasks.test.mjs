import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

// Isolated store BEFORE import (nova-mind captures NOVA_LINK_HOME at load).
const HOME = mkdtempSync(join(tmpdir(), 'nova-agent-tasks-test-'));
process.env.NOVA_LINK_HOME = HOME;

const { breakDown, createTask, checkpoint, resumeTask, completeSubtask, escalateSubtask, listTasks, TASKS_FILE } = await import('../nova-agent-tasks.mjs');
const { readFileSync } = await import('node:fs');

test('breakDown: splits, dedups, bounds, and suggests tiers statically', () => {
  const r = breakDown('Fix the crash in the sync loop.\nThen implement retry backoff.\nThen fix the crash in the sync loop.');
  assert.equal(r.ok, true);
  assert.equal(r.subtasks.length, 2, 'duplicate subtask removed');
  assert.ok(r.subtasks[0].suggestedTier === 'core', 'debug wording routes to core');
  assert.equal(breakDown('').ok, false);
  const long = breakDown('a. one\nb. two\nc. three\nd. four\ne. five\nf. six\ng. seven\nh. eight\ni. nine', { maxSubtasks: 3 });
  assert.ok(long.subtasks.length <= 3);
});

test('createTask: dedups active duplicates, stores with provenance', () => {
  const a = createTask({ objective: 'Repair T001 lru invalidation and verify tests', source: 'owner' });
  assert.equal(a.ok, true);
  assert.equal(a.duplicate, false);
  assert.ok(a.task.subtasks.length >= 1);
  const b = createTask({ objective: 'Repair T001 lru invalidation and verify tests' });
  assert.equal(b.duplicate, true, 'active duplicate recognized');
  assert.equal(b.task.id, a.task.id);
  const raw = JSON.parse(readFileSync(TASKS_FILE, 'utf8'));
  assert.ok(raw.every(t => t.source && t.createdAt), 'provenance fields present');
});

test('checkpoint / resume: bounded checkpoints survive model switch', () => {
  const t = createTask({ objective: 'Long multi-step objective one.\nStep two.\nStep three.' });
  const id = t.task.id;
  checkpoint(id, { note: 'before model switch', state: { cursor: 1 } });
  checkpoint(id, { note: 'mid' });
  const r = resumeTask(id);
  assert.equal(r.ok, true);
  assert.match(r.summary, /resume/);
  const raw = JSON.parse(readFileSync(TASKS_FILE, 'utf8')).find(x => x.id === id);
  assert.equal(raw.checkpoints.length, 2);
  assert.equal(raw.checkpoints[0].state.cursor, 1);
  for (let i = 0; i < 30; i++) checkpoint(id, { note: `cp${i}` });
  const capped = JSON.parse(readFileSync(TASKS_FILE, 'utf8')).find(x => x.id === id);
  assert.ok(capped.checkpoints.length <= 20, 'checkpoint list bounded');
});

test('completeSubtask: advances cursor, completes task, records memory', () => {
  const t = createTask({ objective: 'Do the thing.\nThen verify the thing.' });
  const id = t.task.id;
  const first = t.task.subtasks[0].id;
  completeSubtask(id, first, { evidence: 'tests 4/4 pass (verified)' });
  const mid = JSON.parse(readFileSync(TASKS_FILE, 'utf8')).find(x => x.id === id);
  assert.equal(mid.subtasks[0].status, 'done');
  assert.equal(mid.currentSubtask, 1);
  completeSubtask(id, mid.subtasks[1].id, { evidence: 're-run pass' });
  const done = JSON.parse(readFileSync(TASKS_FILE, 'utf8')).find(x => x.id === id);
  assert.equal(done.status, 'done');
  assert.ok(listTasks({ status: 'done' }).some(x => x.id === id));
});

test('escalateSubtask: flags subtask and records agent→core handoff', () => {
  const t = createTask({ objective: 'Routine prep.\nDeep root-cause analysis of the defect.' });
  const id = t.task.id;
  const hard = t.task.subtasks.find(s => s.suggestedTier === 'core') || t.task.subtasks[1];
  const r = escalateSubtask(id, hard.id, { reason: 'agent confidence 0.3' });
  assert.equal(r.ok, true);
  const raw = JSON.parse(readFileSync(TASKS_FILE, 'utf8')).find(x => x.id === id);
  assert.equal(raw.subtasks.find(s => s.id === hard.id).status, 'escalated');
  const handoffs = JSON.parse(readFileSync(join(HOME, 'memory', 'agent-handoffs.json'), 'utf8'));
  assert.ok(handoffs.some(h => h.from === 'agent' && h.to === 'core' && h.taskId === id));
});

test('unknown ids fail loudly (no silent fabrication)', () => {
  assert.throws(() => checkpoint('task-nope', {}), /unknown task id/);
  assert.throws(() => resumeTask('task-nope'), /unknown task id/);
});
