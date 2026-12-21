import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';

function runScript(source, home, extraEnv = {}) {
  const r = spawnSync(process.execPath, ['--input-type=module', '-e', source], {
    cwd: new URL('..', import.meta.url), encoding: 'utf8', timeout: 60000,
    env: { ...process.env, HOME: home, USERPROFILE: home, NOVA_LINK_HOME: home, ...extraEnv },
  });
  assert.equal(r.status, 0, `${r.stderr.slice(0, 1500)}\n${r.stdout.slice(-500)}`);
  return r.stdout;
}

test('resume from checkpoints: latest checkpoint wins, state and learned solutions survive a fresh process', () => {
  const home = mkdtempSync(join(tmpdir(), 'nova-checkpoint-'));
  try {
    runScript(`
      const { SisterTools } = await import('./nova-tools.mjs');
      const init = await SisterTools.project_init('resume-probe', { goal: 'Prove checkpoint resumption', steps: ['checkpoint', 'verify'], acceptance: ['tests pass'] });
      if (!init.ok) throw new Error('init failed ' + JSON.stringify(init));
      const c1 = await SisterTools.project_checkpoint('resume-probe', { note: 'first milestone', state: 'IN_PROGRESS' });
      if (!c1.ok) throw new Error('checkpoint 1 failed');
      await new Promise(r => setTimeout(r, 15));
      const c2 = await SisterTools.project_checkpoint('resume-probe', { note: 'verified milestone', state: 'VERIFYING' });
      if (!c2.ok) throw new Error('checkpoint 2 failed');
      const learn = await SisterTools.project_learn('resume-probe', { problem: 'Missing file', rootCause: 'Deleted', fix: 'Recreated and read back', evidence: ['read-back pass'] });
      if (!learn.ok) throw new Error('learn failed');
      console.log('SAVED ' + JSON.stringify({ latest: c2.checkpoint }));
    `, home);
    const out = runScript(`
      const { SisterTools } = await import('./nova-tools.mjs');
      const resumed = await SisterTools.project_resume('resume-probe');
      console.log('RESUMED ' + JSON.stringify(resumed));
    `, home);
    const line = out.split('\n').find(l => l.startsWith('RESUMED '));
    assert.ok(line, out.slice(-600));
    const resumed = JSON.parse(line.slice(8));
    assert.equal(resumed.ok, true);
    assert.equal(resumed.workstate.state, 'VERIFYING', 'workstate keeps the latest checkpoint state');
    assert.ok(resumed.latestCheckpoint, 'resume returns the latest checkpoint file');
    assert.ok((resumed.learnedSolutionsIndex || []).some(e => String(e.problem).includes('Missing file')));
    assert.equal(resumed.workstate.steps.length, 2);
  } finally { rmSync(home, { recursive: true, force: true }); }
});

test('persistent experience memory: verified lesson written in one process is recalled in the next', () => {
  const home = mkdtempSync(join(tmpdir(), 'nova-memory-'));
  try {
    runScript(`
      const { SisterMind } = await import('./nova-mind.mjs');
      SisterMind.remember('collective:probe:verified', 'Repair pattern probe: alt-method worked after two failures', { tags: ['collective', 'verified'], source: 'probe' });
      const r = SisterMind.recall('probe');
      if (!r.ok) throw new Error('recall failed');
      console.log('WROTE ' + JSON.stringify(r).slice(0, 200));
    `, home);
    const out = runScript(`
      const { SisterMind } = await import('./nova-mind.mjs');
      const r = SisterMind.recall('probe');
      console.log('RECALL ' + JSON.stringify(r));
    `, home);
    const line = out.split('\n').find(l => l.startsWith('RECALL '));
    assert.ok(line, out.slice(-600));
    const rec = JSON.parse(line.slice(7));
    assert.equal(rec.ok, true);
    assert.match(JSON.stringify(rec), /alt-method worked after two failures/, 'fact survives a fresh process (persistent experience memory)');
  } finally { rmSync(home, { recursive: true, force: true }); }
});

test('two-failure method switching: same method is rejected after two no-progress attempts, alternative is accepted, second failure blocks', () => {
  const home = mkdtempSync(join(tmpdir(), 'nova-recovery-probe-'));
  try {
    runSyncCheck(home);
  } finally { rmSync(home, { recursive: true, force: true }); }
});

function runSyncCheck(home) {
  const lines = runScript(`
    import { createRecoveryTracker, noteAttempt, checkRecoveryAttempt } from './nova-recovery.mjs';
    const tr = createRecoveryTracker();
    const a = { tool: 'run_command', cmd: 'exit 1' };
    const out = { ok: false, exitCode: 1, error: 'failed' };
    const first = noteAttempt(tr, a, out);
    if (first.action === 'switch') throw new Error('single failure must not switch yet');
    if (first.action !== 'continue') throw new Error('expected continue, got ' + first.action);
    const second = noteAttempt(tr, a, out);
    if (second.action !== 'switch') throw new Error('two failures must ask for a method switch, got ' + second.action);
    // Changing arguments on the SAME method (command) does not authorize a retry.
    const same = checkRecoveryAttempt(tr, { tool: 'run_command', cmd: 'exit 2' });
    if (same.allowed) throw new Error('same method with new args must be held after two failures');
    // A different method (sandbox test, verification, inspection) stays available.
    const alt = checkRecoveryAttempt(tr, { tool: 'sandbox_test', code: 'return 1' });
    if (!alt.allowed) throw new Error('alternative method (sandbox) must be allowed');
    const ver = checkRecoveryAttempt(tr, { tool: 'verify', cmd: 'node --test' });
    if (!ver.allowed) throw new Error('verification must remain available after a failure');
    // Alternate method failing twice more blocks further attempts.
    const alt1 = noteAttempt(tr, { tool: 'self_heal', action: 'repair' }, out);
    const alt2 = noteAttempt(tr, { tool: 'self_heal', action: 'repair' }, out);
    if (alt2.action !== 'block') throw new Error('second alternate failure must block, got ' + alt2.action + '/' + alt1.action);
    const afterBlock = checkRecoveryAttempt(tr, { tool: 'run_command', cmd: 'exit 3' });
    if (afterBlock.allowed) throw new Error('blocked tracker must reject further attempts');
    // Verified progress resets the failure state.
    const tr2 = createRecoveryTracker();
    noteAttempt(tr2, a, out); noteAttempt(tr2, a, out);
    const reset = noteAttempt(tr2, { tool: 'verify', cmd: 'node --test' }, { ok: true, verified: true });
    if (reset.action !== 'progress' || tr2.failures !== 0) throw new Error('verified progress must reset failures');
    console.log('RECOVERY ' + JSON.stringify({
      first: first.action, second: second.action, sameAllowed: same.allowed, altAllowed: alt.allowed,
      verifyAllowed: ver.allowed, alt1: alt1.action, alt2: alt2.action, afterBlockAllowed: afterBlock.allowed,
      reset: reset.action, resetFailures: tr2.failures,
    }));
  `, home).split('\n').filter(l => l.startsWith('RECOVERY '));
  assert.equal(lines.length, 1, 'must emit one RECOVERY line');
  const r = JSON.parse(lines[0].slice(9));
  assert.equal(r.first, 'continue');
  assert.equal(r.second, 'switch');
  assert.equal(r.sameAllowed, false);
  assert.equal(r.altAllowed, true);
  assert.equal(r.verifyAllowed, true);
  assert.equal(r.alt2, 'block');
  assert.equal(r.afterBlockAllowed, false);
  assert.equal(r.reset, 'progress');
  assert.equal(r.resetFailures, 0);
}
