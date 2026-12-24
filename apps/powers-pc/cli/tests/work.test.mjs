import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { workSession, pauseGate, inventory } from '../nova-work.mjs';

function fixture(t) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(),'powers-work-'));
  t.after(()=>fs.rmSync(dir,{recursive:true,force:true}));
  const state = () => workSession('repair javascript bug',dir,path.join(dir,'state'));
  const git = (...args) => execFileSync('git',args,{cwd:dir});
  const write = value => fs.writeFileSync(path.join(dir,'sample.js'),value);
  return {dir,state,git,write};
}
const edit = { tool:'edit_file',path:'sample.js' };
const check = { tool:'verify',cmd:'node --test sample.test.js' };
const pass = { ok:true,exitCode:0 };
const fail = { ok:false,exitCode:1,output:'AssertionError private-example' };

test('only matching regression clears a failure and produces a scoped lesson',t=>{
  const {state,dir}=fixture(t);
  const w=state();
  w.observe({...check,tool:'debug_run'},fail,1);
  w.observe(edit,pass,2);
  for (const act of [{tool:'list_dir'}, {tool:'git',args:['status']}, {...check,cwd:'another'}, {...check,cmd:'npm test'}])
    assert.equal(w.observe(act,pass,3).proven,false);
  assert.equal(state().hint(),'');
  assert.equal(w.observe(check,pass,4).proven,true);
  assert.match(state().hint(),/assertion/);
  assert.equal(workSession('python',dir,path.join(dir,'state')).hint(),'');
  assert.doesNotMatch(JSON.stringify(state().status()),/private-example|sample.test/);
  assert.equal(w.observe(edit,pass,5).proven,false);
  assert.equal(w.observe(check,{...pass,timedOut:true},6).proven,false);
});
test('failed edits, stale checks and command chains cannot prove completion',t=>{
  const w=fixture(t).state();
  w.observe(edit,fail,1);
  assert.equal(w.observe(check,pass,2).proven,false);
  w.observe(edit,pass,5);
  assert.equal(w.observe(check,pass,4).proven,false);
  for (const cmd of ['echo test','npm test || true','ls','git status'])
    assert.equal(w.observe({...check,cmd},pass,6).proven,false);
  assert.equal(w.observe(check,pass,7).proven,true);
});
test('delegated tracked diff must remain unchanged through controller checks',t=>{
  const {git,write,state}=fixture(t);
  git('init','-q'); write('original'); git('add','sample.js');
  git('-c','user.name=Test','-c','user.email=test@example.org','commit','-qm','start');
  const w=state();
  const delegate={tool:'delegate'};
  w.observe(delegate,pass,1);
  assert.equal(w.observe(check,pass,2).proven,false);
  write('candidate'); w.observe(delegate,pass,3);
  assert.equal(w.observe(check,pass,4).proven,true);
  write('drift');
  assert.equal(w.observe(check,pass,5).proven,false);
});
test('pause blocks dispatch until resume, cancellation unblocks immediately',async()=>{
  const gate=pauseGate();
  gate.pause();
  let ran=false;
  const action=gate.wait().then(()=>ran=true);
  await Promise.resolve(); assert.equal(ran,false);
  gate.resume(); await action; assert.equal(ran,true);
  gate.pause();
  const controller=new AbortController();
  const cancelled=gate.wait(controller.signal);
  controller.abort();
  await assert.rejects(cancelled,{name:'AbortError'});
});
test('tool presence checks are cached without running local programs',t=>{
  const {dir}=fixture(t);
  const bin=path.join(dir,'node_modules','.bin');
  fs.mkdirSync(bin,{recursive:true});
  fs.writeFileSync(path.join(bin,process.platform==='win32'?'playwright.cmd':'playwright'),'exit 1',{mode:0o700});
  assert.equal(inventory(dir).browser,'playwright');
  assert.equal(inventory(dir),inventory(dir));
});

test('repair rejects ambiguous source, snapshots, and restores after a failed post-check',async t=>{
  const {dir}=fixture(t);
  const source=fs.readFileSync(new URL('../nova-self-heal.mjs',import.meta.url),'utf8');
  fs.writeFileSync(path.join(dir,'nova-self-heal.mjs'),source.replace('os.homedir()',JSON.stringify(dir)));
  fs.copyFileSync(new URL('../nova-runtime-version.mjs',import.meta.url), path.join(dir,'nova-runtime-version.mjs'));
  // Fault injection only in the temporary copy. The second check fails after installation.
  fs.writeFileSync(path.join(dir,'nova-sandbox.mjs'), `
    let count=0;
    export function previewSource(){return ++count===1?{ok:true}:{ok:false,error:'regression'};}
  `);
  const {pathToFileURL}=await import('node:url');
  const {NovaSelfHeal}=await import(pathToFileURL(path.join(dir,'nova-self-heal.mjs')));
  const file=path.join(dir,'sample.mjs');
  const original='export const name="aaa";';
  fs.writeFileSync(file,original);
  await assert.rejects(NovaSelfHeal.repair('sample.mjs','aa','b'),/exactly once/);
  const result=await NovaSelfHeal.repair('sample.mjs','aaa','bbb','test');
  assert.equal(result.rolledBack,true);
  assert.equal(fs.readFileSync(file,'utf8'),original);
  assert.equal(fs.readFileSync(path.join(result.backup,'sample.mjs'),'utf8'),original);
});

test('remote evidence checks exact branch and reports divergence',async t=>{
  const {remoteEvidence}=await import('../nova-work.mjs');
  const {dir,git,write}=fixture(t);
  git('init','-q','-b','main');
  write('first'); git('add','sample.js');
  const commit=()=>git('-c','user.name=Test','-c','user.email=test@example.org','commit','-qam','change');
  commit();
  git('clone','-q','--bare','.',path.join(dir,'origin.git'));
  git('remote','add','origin',path.join(dir,'origin.git'));
  assert.equal((await remoteEvidence(dir)).verified,true);
  write('second'); commit();
  assert.equal((await remoteEvidence(dir)).verified,false);
});

test('actual Node regression fails before edit and passes after repair',t=>{
  const {dir,state,write}=fixture(t);
  const w=state();
  const run=()=> {
    try {
      const env = {...process.env};
      delete env.NODE_TEST_CONTEXT;
      execFileSync(process.execPath,['--test','sample.test.js'],{cwd:dir,stdio:'pipe',env});
      return {ok:true,exitCode:0};
    } catch(e) { return {ok:false,exitCode:e.status,output:String(e.stdout)}; }
  };
  write('module.exports=1');
  fs.writeFileSync(path.join(dir,'sample.test.js'),"require('node:assert/strict').equal(require('./sample.js'),2)");
  const before=run();
  assert.equal(before.ok,false);
  w.observe({...check,tool:'debug_run'},before,1);
  write('module.exports=2');
  w.observe(edit,pass,2);
  const after=run();
  assert.equal(after.ok,true);
  assert.equal(w.observe(check,after,3).matchedRegression,true);
});
