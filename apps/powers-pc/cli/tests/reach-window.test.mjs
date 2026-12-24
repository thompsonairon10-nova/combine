import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import {pathToFileURL} from 'node:url';
import {createReach} from '../nova-reach.mjs';
import {readWindow,windowStats} from '../nova-window.mjs';

async function fixture(t) {
  const dir=await fs.realpath(await fs.mkdtemp(path.join(os.tmpdir(),'powers-')));
  t.after(()=>fs.rm(dir,{recursive:true,force:true}));
  const file=path.join(dir,'sample.mjs');
  const write=value=>fs.writeFile(file,value);
  await write('export default 1');
  return {dir,file,write,reach:createReach(dir,path.join(dir,'receipts'))};
}
const act={action:'handoff',target:'opencode',task:'Update the default',file:'sample.mjs',id:'one',approved:true};
const status={ok:true,opencode:{installed:true}};
const check={...act,action:'check',target:'node'};
test('assistant discovery, bounded task, persistent receipt, local verification and stale file rejection',async t=>{
  const {reach,write,dir}=await fixture(t);
  const calls=[];
  const result=await reach(act,async a=>{
    calls.push(a.action);
    if(a.action==='status')return status;
    await write('export default 2');
    return {ok:true,text:'untrusted report'};
  });
  assert.deepEqual(calls,['status','ask']);
  assert.equal(result.verified,false);
  assert.equal(result.state,'needs-verification');
  const fresh=createReach(dir,path.join(dir,'receipts'));
  assert.equal((await fresh(act,()=>assert.fail())).ok,false);
  assert.equal((await fresh(check,async a=>{
    assert.equal(a.cwd,dir); assert.equal(a.cmd,'node --test');
    return {ok:true,verified:true,exitCode:0};
  })).verified,true);
  await write('export default 3');
  assert.equal((await fresh({...act,action:'status'})).unchanged,false);
  await assert.rejects(fresh(check),/changed/);
  const [scope]=await fs.readdir(path.join(dir,'receipts'));
  assert.doesNotMatch(await fs.readFile(path.join(dir,'receipts',scope,'one.json'),'utf8'),/untrusted report|Update the default/);
});
test('failed discovery, cancellation and uncertain execution never replay',async t=>{
  const {reach}=await fixture(t);
  assert.equal((await reach(act,async()=>({ok:false}))).state,'blocked');
  const request={...act,id:'two'};
  assert.equal((await reach(request,async a=>{
    if(a.action==='status')return status;
    throw Error('disconnected');
  })).state,'uncertain');
  assert.equal((await reach(request,()=>assert.fail())).ok,false);
  await assert.rejects(reach({...act,id:'three'},()=>assert.fail(),AbortSignal.abort()),/abort/i);
});
test('second concurrent handoff is blocked and no-change is never certified',async t=>{
  const {reach}=await fixture(t);
  const result=await reach(act,async a=>{
    if(a.action==='status')return status;
    assert.equal((await reach({...act,id:'second'},()=>assert.fail())).ok,false);
    return {ok:true};
  });
  assert.equal(result.state,'no-change');
  await assert.rejects(reach(check),/existing changed/);
});
test('reject unapproved, secret-bearing and escaped handoffs',async t=>{
  const {reach}=await fixture(t);
  for(const bad of [{approved:false},{file:'../other.js'},{task:'include password'},{id:'../other'},{target:'unknown'}])
    await assert.rejects(reach({...act,...bad}));
});
test('sparse windows preserve UTF8, CRLF, EOF, invalidate on rewrite and reuse offsets',async t=>{
  const {file,write}=await fixture(t);
  const text='🌲'.repeat(16383)+'abc🌲\r\n'+'code\r\n'.repeat(20000);
  await write(text);
  assert.equal((await readWindow(file,1,1)).content,'1: '+text.split('\r')[0]);
  const initial=windowStats();
  const rows=await Promise.all(Array.from({length:10},()=>readWindow(file,20001,20002)));
  assert.equal(rows[0].content,'20001: code\n20002: ');
  assert.equal(windowStats().scanned,initial.scanned);
  assert.equal(windowStats().hits,initial.hits+10);
  await write('next\nline');
  assert.equal((await readWindow(file,2,2)).content,'2: line');
  assert.equal((await readWindow(file,3,4)).content,'');
});
test('incremental rebuild checks changed modules again',async t=>{
  const {dir,write}=await fixture(t);
  for(const name of ['nova-self-heal.mjs','nova-sandbox.mjs','nova-runtime-version.mjs']) {
    const source=await fs.readFile(new URL('../'+name,import.meta.url),'utf8');
    await fs.writeFile(path.join(dir,name),source.replace('os.homedir()',JSON.stringify(dir)));
  }
  const {NovaSelfHeal}=await import(pathToFileURL(path.join(dir,'nova-self-heal.mjs')));
  assert.equal((await NovaSelfHeal.rebuild()).reused,0);
  assert.equal((await NovaSelfHeal.rebuild()).reused,4);
  await write('export default ;');
  const result=await NovaSelfHeal.rebuild();
  assert.equal(result.reused,3);
  assert.equal(result.ok,false);
});

test('existing group status is read-only, excludes content, and reports stale evidence',async t=>{
  const {groupReachStatus}=await import('../nova-reach.mjs');
  const {reach,write}=await fixture(t);
  assert.equal(await groupReachStatus('regular message',reach),null);
  assert.equal(await groupReachStatus('/reach handoff abc codex sample.mjs edit',reach),null);
  assert.match(await groupReachStatus('/reach list',reach),/codex/);
  await reach({...act,target:'codex'},async a=>{
    if(a.action==='status')return {ok:true,codex:{installed:true}};
    await write('export default 22');return {ok:true};
  });
  await reach(check,async()=>({ok:true,verified:true,exitCode:0}));
  assert.equal(await groupReachStatus('/reach status one',reach),'one · codex · checked · local node check passed');
  await write('export default 23');
  assert.match(await groupReachStatus('/reach status one',reach),/not verified/);
});
test('explicit cross-assistant continuation shares only the checked file and suite',async t=>{
  const {reach,write}=await fixture(t);
  await reach({...act,target:'hermes'},async a=>{
    if(a.action==='status')return {ok:true,hermes:{installed:true}};
    await write('export default 3');return {ok:true,text:'private report'};
  });
  const next={...act,id:'two',target:'antigravity',parent:'one',task:'Add comments'};
  await assert.rejects(reach(next),/verified/);
  await reach(check,async()=>({ok:true,verified:true,exitCode:0}));
  let prompt;
  const result=await reach(next,async a=>{
    if(a.action==='status')return {ok:true,agy:{installed:true}};
    prompt=a.prompt;
    await write('export default 3 // documented');
    return {ok:true};
  });
  assert.equal(result.state,'needs-verification');
  assert.match(prompt,/locally checked node/);
  assert.doesNotMatch(prompt,/private report|Update the default/);
});
