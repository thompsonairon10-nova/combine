import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, readFileSync, rmSync, writeFileSync, copyFileSync, renameSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const home = mkdtempSync(join(tmpdir(), 'nova-transaction-test-'));
process.env.NOVA_LINK_HOME = home;
const { snapshotFiles, restoreTransaction } = await import('../nova-transaction.mjs');

test.after(() => rmSync(home, { recursive: true, force: true }));

function fixture(t) {
  const dir = mkdtempSync(join(home, 'live-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const a = join(dir, 'a.txt'); const b = join(dir, 'b.txt');
  writeFileSync(a, 'snapshot-a'); writeFileSync(b, 'snapshot-b');
  const snapshot = snapshotFiles([a, b], { label: 'rollback test' });
  assert.equal(snapshot.ok, true);
  writeFileSync(a, 'live-a'); writeFileSync(b, 'live-b');
  return { a, b, id: snapshot.id };
}

test('restore staging failure leaves every live file intact', t => {
  const f = fixture(t); let calls = 0;
  const result = restoreTransaction(f.id, { copy(src, dest) {
    calls++;
    if (calls === 2) throw new Error('injected staging failure');
    copyFileSync(src, dest);
  } });
  assert.equal(result.ok, false);
  assert.equal(result.recoverable, false);
  assert.equal(readFileSync(f.a, 'utf8'), 'live-a');
  assert.equal(readFileSync(f.b, 'utf8'), 'live-b');
});

test('restore install failure rolls back already replaced files', t => {
  const f = fixture(t); let calls = 0;
  const result = restoreTransaction(f.id, { install(src, dest) {
    calls++;
    if (calls === 2) throw new Error('injected second install failure');
    renameSync(src, dest);
  } });
  assert.equal(result.ok, false);
  assert.equal(result.recoverable, false);
  assert.equal(readFileSync(f.a, 'utf8'), 'live-a');
  assert.equal(readFileSync(f.b, 'utf8'), 'live-b');
});

test('restore recreates deleted files and reverses creation on failure', t => {
  const f = fixture(t);
  rmSync(f.a);
  const r = restoreTransaction(f.id, {install(src,dest) {
    if (dest === f.b && src.endsWith('.tmp')) throw Error('install failed');
    renameSync(src,dest);
  }});
  assert.equal(r.ok,false);
  assert.throws(() => readFileSync(f.a), {code:'ENOENT'});
  assert.equal(restoreTransaction(f.id).ok,true);
  assert.equal(readFileSync(f.a,'utf8'),'snapshot-a');
});

test('preserve in-place edits before initial verification and recover unaffected files', t=>{
  const f=fixture(t);
  const result=restoreTransaction(f.id,{install(src,dest){
    renameSync(src,dest);
    if(dest===f.b) writeFileSync(dest,'bad');
  }});
  assert.equal(result.ok,false);
  assert.equal(readFileSync(f.a,'utf8'),'live-a');
  assert.equal(readFileSync(f.b,'utf8'),'bad');
  assert.equal(result.recoverable,true);
  assert.equal(result.backups.length,1);
  assert.equal(readFileSync(result.backups[0],'utf8'),'live-b');
});

test('rollback preserves edits made after a verified replacement',t=>{
  const f=fixture(t);
  const result=restoreTransaction(f.id,{install(src,dest){
    if(dest===f.b){
      writeFileSync(f.a,'edited during restore');
      throw Error('second file failed');
    }
    renameSync(src,dest);
  }});
  assert.equal(result.ok,false);
  assert.equal(result.recoverable,true);
  assert.equal(readFileSync(f.a,'utf8'),'edited during restore');
  assert.ok(result.backups.some(p=>readFileSync(p,'utf8')==='live-a'));
});
