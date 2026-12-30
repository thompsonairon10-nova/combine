import test from 'node:test';
import assert from 'node:assert/strict';
import {mkdtempSync,writeFileSync,existsSync,rmSync} from 'node:fs';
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
