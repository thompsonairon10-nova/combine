import test from 'node:test';
import assert from 'node:assert/strict';
import { createRecoveryTracker, checkRecoveryAttempt, noteAttempt } from '../nova-recovery.mjs';

const fail = { ok: false, error: 'failure' };
const command = cmd => ({ tool: 'run_command', cmd });
const inspect = { tool: 'read_file', path: 'missing' };

test('argument changes and different errors do not reset the failure count', () => {
  const t = createRecoveryTracker();
  assert.equal(noteAttempt(t, command('one'), fail).action, 'continue');
  assert.equal(noteAttempt(t, command('two'), { ok: false, error: 'other' }).action, 'switch');
  assert.equal(checkRecoveryAttempt(t, command('three')).allowed, false);
  assert.equal(checkRecoveryAttempt(t, inspect).allowed, true);
});

test('successful observations and approval holds do not clear failures', () => {
  const t = createRecoveryTracker();
  noteAttempt(t, command('one'), fail);
  assert.equal(noteAttempt(t, inspect, { ok: true }).action, 'observed');
  assert.equal(noteAttempt(t, inspect, { ok: false, needsApproval: true }).action, 'exempt');
  assert.equal(t.failures, 1);
  noteAttempt(t, { tool: 'verify' }, { ok: false, verified: true });
  assert.equal(t.failures, 2);
  assert.equal(noteAttempt(t, { tool: 'verify' }, { ok: true, verified: true }).action, 'progress');
  assert.equal(t.failures, 0);
});

test('repeated failed alternatives stop after the recovery budget', () => {
  const t = createRecoveryTracker();
  noteAttempt(t, command('one'), fail);
  noteAttempt(t, command('two'), fail);
  noteAttempt(t, inspect, fail);
  assert.equal(noteAttempt(t, inspect, fail).action, 'block');
  assert.equal(checkRecoveryAttempt(t, { tool: 'verify' }).allowed, false);
});

test('verification remains available during recovery', () => {
  const t = createRecoveryTracker();
  noteAttempt(t, command('one'), fail);
  noteAttempt(t, command('two'), fail);
  assert.equal(checkRecoveryAttempt(t, { tool: 'verify' }).allowed, true);
  noteAttempt(t, { tool: 'verify' }, { ok: true, verdict: 'PASS' });
  assert.equal(checkRecoveryAttempt(t, command('three')).allowed, true);
});

test('rejected methods allow time to select an alternative', () => {
  const t = createRecoveryTracker();
  noteAttempt(t, command('one'), fail);
  noteAttempt(t, command('two'), fail);
  assert.equal(checkRecoveryAttempt(t, command('three')).allowed, false);
  assert.equal(checkRecoveryAttempt(t, command('four')).allowed, false);
  assert.equal(t.blocker, '');
  assert.equal(checkRecoveryAttempt(t, { tool: 'sandbox_test' }).allowed, true);
  assert.equal(checkRecoveryAttempt(t, { tool: 'read_file' }).allowed, true);
});
