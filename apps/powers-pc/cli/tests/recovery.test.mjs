import test from 'node:test';
import assert from 'node:assert/strict';
import { createRecoveryTracker, checkRecoveryAttempt, noteAttempt } from '../nova-recovery.mjs';

const fail = { ok: false, error: 'failure' };
const command = cmd => ({ tool: 'run_command', cmd });
const inspect = { tool: 'read_file', path: 'missing' };

test('argument changes and different errors do not reset the failure count', () => {
  const t = createRecoveryTracker();
  assert.equal(noteAttempt(t, command('build one'), fail).action, 'continue');
  assert.equal(noteAttempt(t, command('build two'), { ok: false, error: 'other' }).action, 'switch');
  assert.equal(checkRecoveryAttempt(t, command('build three')).allowed, false);
  assert.equal(checkRecoveryAttempt(t, inspect).allowed, true);
});

test('successful observations and approval holds do not clear failures', () => {
  const t = createRecoveryTracker();
  noteAttempt(t, command('build one'), fail);
  assert.equal(noteAttempt(t, inspect, { ok: true }).action, 'observed');
  assert.equal(noteAttempt(t, inspect, { ok: false, needsApproval: true }).action, 'exempt');
  assert.equal(t.failures, 1);
  noteAttempt(t, { tool: 'verify' }, { ok: false, verified: true });
  assert.equal(t.failures, 2);
  assert.equal(noteAttempt(t, { tool: 'verify' }, { ok: true, verified: true }).action, 'progress');
  assert.equal(t.failures, 0);
});

test('failed alternatives redirect without blocking verification', () => {
  const t = createRecoveryTracker();
  noteAttempt(t, command('build one'), fail);
  noteAttempt(t, command('build two'), fail);
  noteAttempt(t, inspect, fail);
  assert.equal(noteAttempt(t, inspect, fail).action, 'switch');
  assert.equal(checkRecoveryAttempt(t, { tool: 'verify' }).allowed, true);
});

test('verification remains available during recovery', () => {
  const t = createRecoveryTracker();
  noteAttempt(t, command('build one'), fail);
  noteAttempt(t, command('build two'), fail);
  assert.equal(checkRecoveryAttempt(t, { tool: 'verify' }).allowed, true);
  noteAttempt(t, { tool: 'verify' }, { ok: true, verdict: 'PASS' });
  assert.equal(checkRecoveryAttempt(t, command('build three')).allowed, true);
});

test('rejected methods allow time to select an alternative', () => {
  const t = createRecoveryTracker();
  noteAttempt(t, command('build one'), fail);
  noteAttempt(t, command('build two'), fail);
  assert.equal(checkRecoveryAttempt(t, command('build three')).allowed, false);
  assert.equal(checkRecoveryAttempt(t, command('build four')).allowed, false);
  assert.equal(t.blocker, '');
  assert.equal(checkRecoveryAttempt(t, { tool: 'sandbox_test' }).allowed, true);
  assert.equal(checkRecoveryAttempt(t, { tool: 'read_file' }).allowed, true);
});

import {continueWindow, canConfirm, verificationPassed, recoveryReceipt} from '../nova-recovery.mjs';

test('productive segments retain diagnostics and respect configured ceilings', () => {
  const t=createRecoveryTracker();
  noteAttempt(t,command('broken'),fail);
  for(let i=1;i<160;i++) noteAttempt(t,inspect,{ok:true,content:'line '+i});
  assert.equal(t.segment,5);
  assert.equal(recoveryReceipt(t).diagnostics.length,1);
  assert.equal(continueWindow(t,true),false);
  assert.equal(continueWindow(t,false),true);
  assert.equal(continueWindow(t,false),false);
});

test('walls require a different method and do not consume the error allowance', () => {
  const t=createRecoveryTracker();
  for(let i=0;i<130;i++) {
    const act=command('probe'+i);
    assert.equal(checkRecoveryAttempt(t,act).allowed,true);
    assert.equal(noteAttempt(t,act,{ok:false,status:'BLOCKED'}).action,'switch');
    assert.equal(checkRecoveryAttempt(t,act).allowed,false);
    assert.equal(continueWindow(t,false),true);
  }
  assert.equal(t.totalFailures,0);
  assert.equal(t.pivots,3);
  noteAttempt(t,inspect,{ok:true,content:'missing prerequisite'});
  noteAttempt(t,command('new'),{wall:true});
  assert.equal(t.pivots,4);
  for(let i=0;i<99;i++) noteAttempt(t,command('test'+i),fail);
  assert.equal(t.blocker,'');
  assert.equal(noteAttempt(t,command('final'),fail).action,'block');
  assert.equal(noteAttempt(t,inspect,{ok:true,content:'later'}).action,'block');
  assert.equal(continueWindow(t,false),false);
});

test('timestamps and argument churn cannot buy another segment', () => {
  const t=createRecoveryTracker();
  for(let i=0;i<64;i++) {
    const r=noteAttempt(t,command('cat '+i),{ok:true,stdout:'data '+(1700000000000+i)});
    if(i===6) assert.equal(r.action,'switch');
  }
  assert.equal(t.evidence.size,1);
  assert.equal(t.segment,1);
});

test('holds remain unresolved and never cause automatic pivots', () => {
  for(const out of [{status:'RUNNING'},{needsApproval:true},{error:'STOP'},{error:'protected'},{status:'CANCELLED'}]) {
    const t=createRecoveryTracker();
    assert.equal(noteAttempt(t,inspect,out).action,'exempt');
    assert.equal(t.totalFailures+t.pivots+t.walls,0);
    assert.equal(canConfirm(t,1,2,0),false);
  }
});

test('completion needs a current successful check and completed steps', () => {
  const t=createRecoveryTracker();
  for(const out of [null,{ok:true},{verified:true,exitCode:1},{verified:true,blocked:true},{verified:true,timedOut:true}])
    assert.equal(verificationPassed(out),false);
  assert.equal(verificationPassed({ok:true,exitCode:0}),true);
  for(const args of [[0,0,0],[3,2,0],[1,2,1],[1,2,0,{steps:[{done:false}]}]])
    assert.equal(canConfirm(t,...args),false);
  assert.equal(canConfirm(t,1,2,0),true);
});

import {readFileSync} from 'node:fs';
import {runInNewContext} from 'node:vm';

test('controller keeps failed checks unresolved across unrelated successes', () => {
  const src=readFileSync(new URL('../nova-powers.mjs',import.meta.url),'utf8');
  const between=(start,end)=>{
    const i=src.indexOf(start), j=src.indexOf(end,i);
    assert.ok(i>=0 && j>i);
    return src.slice(i,j);
  };
  const helpers=['isCheckCommand','isInspectionCommand'].map(name=>
    between('export function '+name,'\n}').slice(7)+'\n}').join('\n');
  const code=helpers+'\n'+between('  const checkKeyOf =','\n')+
    '\nlet lastMutatingAction=0,lastVerifiedAction=0,actionNumber=0;const failedChecks=new Map();'+
    '((act,out)=>{actionNumber++;'+between('{ // Verify-before-done','      const progress = work.observe')+
    'return [lastMutatingAction,lastVerifiedAction,failedChecks.size]})';
  const step=runInNewContext(code,{verificationPassed,input:'repair app'});
  const pass={ok:true,exitCode:0};
  const check=command('node --test app.test.js');
  assert.deepEqual([...step({tool:'write_file'}, {ok:true})],[1,0,0]);
  assert.deepEqual([...step(check,fail)],[1,0,1]);
  assert.deepEqual([...step(command('node --check app.js'),pass)],[1,0,1]);
  assert.deepEqual([...step({...check,cwd:'other'},pass)],[1,0,1]);
  assert.deepEqual([...step(check,pass)],[1,5,0]);
  assert.deepEqual([...step(command('cat app.js'),pass)],[1,5,0]);
  assert.deepEqual([...step({tool:'write_file'},{ok:true})],[7,5,0]);
});
