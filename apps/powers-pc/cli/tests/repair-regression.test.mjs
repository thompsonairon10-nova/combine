import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync,utimesSync,mkdirSync,mkdtempSync,writeFileSync,existsSync,rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {Worker} from 'node:worker_threads';
import {runBounded} from '../nova-bounded-worker.mjs';
const dir = mkdtempSync(join(tmpdir(),'nova-repair-'));
process.env.HOME=dir;
process.env.NOVA_LINK_HOME=dir;
test.after(()=>rmSync(dir,{recursive:true,force:true}));
const {SisterTools:t}=await import('../nova-tools.mjs');
test('environment and verification changes require fresh runs',async()=>{
  const cmd='echo "$NOVA_TEST_VALUE"';
  for(const value of ['one','two']){
    const result=await t.run_command(cmd,{env:{NOVA_TEST_VALUE:value}});
    assert.equal(result.stdout.trim(),value);
  }
  const file=join(dir,'flag');
  writeFileSync(file,'x');
  const check='test -f "'+file+'"';
  assert.equal((await t.verify(check)).verified,true);
  rmSync(file);
  assert.equal((await t.verify(check)).verified,false);
  assert.equal((await t.run_command(check)).ok,false);
});
test('worker completes, times out and cancels without late writes',async()=>{
  const file=join(dir,'task.mjs'), marker=join(dir,'late');
  writeFileSync(file,`import fs from 'node:fs';
    export function fast(){return 7}
    export async function slow(path){await new Promise(r=>setTimeout(r,500));fs.writeFileSync(path,'x')}`);
  assert.equal(await runBounded(file,['fast'],[],null,3000,'test'),7);
  assert.equal((await runBounded(file,['slow'],[marker],null,200,'test')).timedOut,true);
  const c=new AbortController();
  const r=runBounded(file,['slow'],[marker],c.signal,3000,'test');
  setTimeout(()=>c.abort(),100);
  assert.equal((await r).cancelled,true);
  await new Promise(r=>setTimeout(r,600));
  assert.equal(existsSync(marker),false);
});
test('parallel writers retain every key',async()=>{
  const url=new URL('../nova-shared-state.mjs',import.meta.url).href;
  await Promise.all(Array.from({length:8},(_,i)=>new Promise((resolve,reject)=>{
    const w=new Worker(`import('${url}').then(m=>{if(!m.setSharedState('test','k${i}',${i}).ok)throw Error('locked')})`,{eval:true});
    w.on('error',reject);w.on('exit',code=>code?reject(Error(String(code))):resolve());
  })));
  assert.equal(Object.keys((await import(url)).getSharedState('test').state).length,8);
});

test('abandoned legacy locks cannot block writes or hide previous data',async()=>{
  const root=join(dir,'.nova-cli','shared-sessions');
  mkdirSync(join(root,'old.json.lock'),{recursive:true});
  writeFileSync(join(root,'old.json'),JSON.stringify({state:{existing:42}}));
  const state=await import('../nova-shared-state.mjs');
  assert.equal(state.setSharedState('old','new',5).ok,true);
  assert.deepEqual(state.getSharedState('old').state,{existing:42,new:5});
  assert.equal(state.listSharedSessions().filter(x=>x==='old').length,1);
});
test('abort stops an active synchronous subprocess before its delayed write',async()=>{
  const file=join(dir,'process.mjs'), ready=join(dir,'ready'), late=join(dir,'late-child');
  writeFileSync(file,`import {spawnSync} from 'node:child_process';
    export function run(a,b){spawnSync(process.execPath,['-e',"const fs=require('fs');fs.writeFileSync(process.argv[1],'x');setTimeout(()=>fs.writeFileSync(process.argv[2],'x'),650)",a,b]);return true}`);
  const c=new AbortController();
  const pending=runBounded(file,['run'],[ready,late],c.signal,5000,'test');
  for(let i=0;i<150&&!existsSync(ready);i++)await new Promise(r=>setTimeout(r,20));
  c.abort();
  assert.equal((await pending).cancelled,true);
  assert.ok(existsSync(ready));
  await new Promise(r=>setTimeout(r,750));
  assert.equal(existsSync(late),false);
});

test('cancelling validation leaves no registered recipe',async()=>{
  const factory=await import('../nova-skill-factory.mjs');
  const registry=await import('../nova-skill-registry.mjs');
  const controller=new AbortController();
  const result=await factory.runSkillFactory({
    objective:'count the vowels in a text string',recipe:'vowel-count',input:{text:'Nova'}
  },{signal:controller.signal,onState(state){
    if(state==='TESTING')controller.abort();
  }});
  assert.equal(result.state,'CANCELLED');
  assert.equal(registry.getSkill('vowel-count')?.verified,undefined);
  const repair=await factory.repairSkill('vowel-count',{signal:controller.signal});
  assert.equal(repair.state,'CANCELLED');
});

test('legacy view stays current and only obsolete state temps are removed',async()=>{
 const state=await import('../nova-shared-state.mjs');
 const file=join(dir,'.nova-cli','shared-sessions','compat.json');
 state.setSharedState('compat','one',1);
 const stale=file+'.keys/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa.tmp';
 writeFileSync(stale,'partial');
 utimesSync(stale,new Date(0),new Date(0));
 state.setSharedState('compat','two',2);
 assert.deepEqual(JSON.parse(readFileSync(file,'utf8')).state,{one:1,two:2});
 assert.equal(existsSync(stale),false);
});
test('registration refusal restores original markdown and removes new files',async()=>{
 const {registerMarkdown,syncReport}=await import('../nova-skill-factory.mjs');
 const file=join(dir,'example.md');
 writeFileSync(file,'original');
 assert.equal(registerMarkdown(file,'draft',()=>({ok:false})).ok,false);
 assert.equal(readFileSync(file,'utf8'),'original');
 rmSync(file);
 assert.throws(()=>registerMarkdown(file,'draft',()=>{throw Error('failed')}));
 assert.equal(existsSync(file),false);
 assert.equal(syncReport(()=>({ok:true,copies:[{dest:'test',error:'denied'}]})).ok,false);
 assert.equal(syncReport(()=>{throw Error('offline')}).error,'offline');
});
test('a lost parent stops a busy job and its ordinary descendants',async t=>{
 if(process.platform==='win32')return t.skip('POSIX process groups');
 const {spawn}=await import('node:child_process');
 const owner=join(dir,'owner.mjs'),work=join(dir,'owned.mjs');
 const ready=join(dir,'owned-ready'),late=join(dir,'owned-late');
 writeFileSync(work,`import {spawnSync} from 'node:child_process';
 export function run(a,b){spawnSync(process.execPath,['-e',"const fs=require('fs');fs.writeFileSync(process.argv[1],'ok');setTimeout(()=>fs.writeFileSync(process.argv[2],'x'),1300)",a,b])}`);
 const url=new URL('../nova-bounded-worker.mjs',import.meta.url).href;
 writeFileSync(owner,`import {runBounded} from '${url}';await runBounded(process.argv[2],['run'],process.argv.slice(3),null,6000,'job')`);
 const proc=spawn(process.execPath,[owner,work,ready,late],{stdio:'ignore'});
 try {
   for(let i=0;i<200&&!existsSync(ready);i++) await new Promise(r=>setTimeout(r,20));
   assert.ok(existsSync(ready));
 } finally {proc.kill('SIGKILL')}
 await new Promise(r=>setTimeout(r,1550));
 assert.equal(existsSync(late),false);
});

test('failed compatibility export identifies the already committed key',async()=>{
  const state=await import('../nova-shared-state.mjs');
  const file=join(dir,'.nova-cli','shared-sessions','broken.json');
  mkdirSync(file,{recursive:true});
  const result=state.setSharedState('broken','count',42);
  assert.equal(result.ok,false);
  assert.equal(result.committed,true);
  assert.equal(result.key,'count');
  rmSync(file,{recursive:true});
  assert.equal(state.getSharedState('broken').state.count,42);
});

test('failed registration leaves an identical concurrent replacement intact',async()=>{
  const {registerMarkdown}=await import('../nova-skill-factory.mjs');
  const {renameSync}=await import('node:fs');
  const file=join(dir,'parallel.md');
  writeFileSync(file,'original');
  const result=registerMarkdown(file,'draft',()=>{
    writeFileSync(file+'.other','draft');
    renameSync(file+'.other',file);
    return {ok:false};
  });
  assert.equal(result.ok,false);
  assert.equal(readFileSync(file,'utf8'),'draft');
});
