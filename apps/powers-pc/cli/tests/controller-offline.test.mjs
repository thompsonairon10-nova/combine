import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';

test('controller switches methods and stops after alternative failures offline', () => {
  const dir = mkdtempSync(join(tmpdir(), 'nova-controller-test-'));
  try {
    const source = `
      import net from 'node:net';
      net.Socket.prototype.connect = () => { throw Error('Network disabled'); };
      const actions = [
        {tool:'run_command',cmd:'exit 1'},
        {tool:'run_command',cmd:'exit 2'},
        {tool:'read_file',path:process.env.NOVA_LINK_HOME+'/missing-one'},
        {tool:'read_file',path:process.env.NOVA_LINK_HOME+'/missing-two'}
      ];
      let calls = 0;
      global.fetch = async () => {
        const action = actions[calls++];
        if (!action) throw Error('Unexpected model request');
        const content = '\\x60\\x60\\x60action\\n' + JSON.stringify(action) + '\\n\\x60\\x60\\x60';
        const frame = JSON.stringify({choices:[{delta:{content},finish_reason:null}]});
        return new Response('data: '+frame+'\\n\\ndata: [DONE]\\n\\n',
          {headers:{'content-type':'text/event-stream'}});
      };
      const {runSisterRequest} = await import('./nova-powers.mjs');
      const result = await runSisterRequest('Fix the test', {recordHistory:false});
      console.log('RESULT '+JSON.stringify({result,calls}));
    `;
    const r = spawnSync(process.execPath, ['--input-type=module', '-e', source], {
      cwd: new URL('..', import.meta.url), encoding: 'utf8', timeout: 30000,
      env: { ...process.env, HOME: dir, USERPROFILE: dir, NOVA_LINK_HOME: dir,
        OPENROUTER_API_KEY: 'offline-test-placeholder', NOVA_OPENROUTER_API_KEY: 'offline-test-placeholder' }
    });
    assert.equal(r.status, 0, r.stderr.slice(0, 1000));
    const line = r.stdout.split('\n').find(x => x.startsWith('RESULT '));
    assert.ok(line, r.stdout.slice(-1000));
    const result = JSON.parse(line.slice(7));
    assert.match(result.result, /couldn.t complete the task after several attempts/i);
    assert.equal(result.calls, 4);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test('saved jobs reconcile without replay and cancellation is honored', () => {
  const dir = mkdtempSync(join(tmpdir(), 'nova-reconcile-test-'));
  try {
    const source = `
      import assert from 'node:assert/strict';
      import fs from 'node:fs';
      import path from 'node:path';
      import net from 'node:net';
      net.Socket.prototype.connect = () => { throw Error('Network disabled'); };
      global.fetch = async () => { throw Error('Unexpected model call'); };
      const {runSisterRequest,resumeInterruptedJobs} = await import('./nova-powers.mjs');
      const {requestJobId,fingerprint,writeJobRecord,readJobRecord} = await import('./nova-job-state.mjs');
      const jobs = path.join(process.env.HOME,'.nova-cli','jobs');
      const id = requestJobId('same-request');
      writeJobRecord(jobs,{id,ownerPid:2147483647,inputHash:fingerprint('task'),status:'running',phase:'executing'});
      assert.deepEqual(await resumeInterruptedJobs(),[id]);
      assert.equal(readJobRecord(jobs,id).status,'blocked');
      assert.match(await runSisterRequest('task',{requestId:'same-request'}),/reconcile/);
      assert.match(await runSisterRequest('different',{requestId:'same-request'}),/different task/);
      const signal = AbortSignal.abort(new Error('Cancelled'));
      await assert.rejects(runSisterRequest('cancelled task',{signal}),/Cancelled/);
    `;
    const r = spawnSync(process.execPath,['--input-type=module','-e',source],{
      cwd:new URL('..',import.meta.url),encoding:'utf8',timeout:30000,
      env:{...process.env,HOME:dir,USERPROFILE:dir,NOVA_LINK_HOME:dir}
    });
    assert.equal(r.status,0,r.stderr.slice(0,1000));
  } finally { rmSync(dir,{recursive:true,force:true}); }
});
