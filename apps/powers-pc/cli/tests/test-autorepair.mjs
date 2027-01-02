import test from 'node:test';
import assert from 'node:assert/strict';
import { normalizeDiagnostic, runIsolatedRepair, hasSuccessfulRepair } from '/Users/aironthompson/Nova-Powers-CLI/nova-phone-autorepair.mjs';

test('normalizeDiagnostic produces stable signature', () => {
  const d = normalizeDiagnostic({ failure:'tests-failed', detail:'x', file:'a.kt' });
  assert.equal(d.failure, 'tests-failed');
  assert.equal(typeof d.signature, 'string');
  assert.equal(d.signature.length, 24);
});

test('runIsolatedRepair refuses without approval', async () => {
  const r = await runIsolatedRepair({ diagnostic:{ failure:'tests-failed', suggestedFix:{kind:'replace',file:'project/src/com/nova/agent/NovaSelfHeal.kt',find:'x',replace:'y'} } }, { approved:false, dryRun:true, sourceDir:'/Users/aironthompson/nova' });
  assert.equal(r.ok, false);
  assert.match(r.error, /approval/i);
});

test('runIsolatedRepair dry-run applies evidence-based patch in isolated worktree', async () => {
  const r = await runIsolatedRepair({ diagnostic:{ failure:'tests-failed', suggestedFix:{kind:'replace',file:'project/src/com/nova/agent/NovaSelfHeal.kt',find:'NovaSelfHeal',replace:'NovaSelfHeal'} } }, { approved:true, dryRun:true, sourceDir:'/Users/aironthompson/nova' });
  // replace same string is invalid (no-op) so it should fail safely; but verifies worktree/flow
  assert.equal(r.ok, false);
  assert.equal(r.sourceRevision.ok, true);
});

test('runIsolatedRepair rejects missing evidence patch', async () => {
  const r = await runIsolatedRepair({ diagnostic:{ failure:'tests-failed', detail:'no patch' } }, { approved:true, dryRun:true, sourceDir:'/Users/aironthompson/nova' });
  assert.equal(r.ok, false);
  assert.match(r.error, /evidence-based/i);
});
