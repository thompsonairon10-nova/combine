import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';

// Offline harness: network disabled, fetch mocked to emit a scripted sequence of
// assistant turns. Each entry is either an action object or a plain reply text.
function runScript(actions, prompt = 'Fix the failing test') {
  const dir = mkdtempSync(join(tmpdir(), 'nova-verify-guard-'));
  const steps = JSON.stringify(actions);
  const source = `
    import net from 'node:net';
    net.Socket.prototype.connect = () => { throw Error('Network disabled'); };
    const actions = ${steps};
    let calls = 0;
    global.fetch = async () => {
      const item = actions[calls++];
      if (item === undefined) throw Error('Unexpected model request ' + calls);
      const content = typeof item === 'string' ? item : '\\x60\\x60\\x60action\\n' + JSON.stringify(item) + '\\n\\x60\\x60\\x60';
      const frame = JSON.stringify({choices:[{delta:{content},finish_reason:null}]});
      return new Response('data: '+frame+'\\n\\ndata: [DONE]\\n\\n', {headers:{'content-type':'text/event-stream'}});
    };
    const {runSisterRequest} = await import('./nova-powers.mjs');
    const result = await runSisterRequest(${JSON.stringify(prompt)}, {recordHistory:false});
    console.log('RESULT '+JSON.stringify({result,calls}));
  `;
  try {
    const r = spawnSync(process.execPath, ['--input-type=module', '-e', source], {
      cwd: new URL('..', import.meta.url), encoding: 'utf8', timeout: 60000,
      env: { ...process.env, HOME: dir, USERPROFILE: dir, NOVA_LINK_HOME: dir,
        OPENROUTER_API_KEY: 'offline-test-placeholder', NOVA_OPENROUTER_API_KEY: 'offline-test-placeholder' },
    });
    assert.equal(r.status, 0, r.stderr.slice(0, 1200));
    const line = r.stdout.split('\n').find(x => x.startsWith('RESULT '));
    assert.ok(line, r.stdout.slice(-1200));
    return JSON.parse(line.slice(7));
  } finally { rmSync(dir, { recursive: true, force: true }); }
}

test('failed verification is preserved: a later successful read-only call cannot hide it, completion claim stays unverified', () => {
  const { result, calls } = runScript([
    { tool: 'verify', cmd: 'node -e "process.exit(1)"' },
    { tool: 'read_file', path: 'package.json' },
    'Done — fixed and verified.',
    { tool: 'verify', cmd: 'node -e "process.exit(1)"' },
    'Done — fixed.',
    'Done — fixed.',
  ]);
  assert.match(result, /has not been verified yet/i, `completion claim must stay unverified, got: ${result.slice(0, 200)}`);
  assert.equal(calls, 6, 'the failed check must trigger the verify bounce twice');
});

test('empty verify command is rejected and cannot serve as a verification receipt', () => {
  const dir = mkdtempSync(join(tmpdir(), 'nova-empty-verify-'));
  try {
    const source = `
      import net from 'node:net';
      net.Socket.prototype.connect = () => { throw Error('Network disabled'); };
      const mod = await import('./nova-powers.mjs');
      const r = await mod.executeAction({tool:'verify', cmd:''}, async()=>'', false, undefined, 0);
      console.log('OUT '+JSON.stringify(r));
    `;
    const proc = spawnSync(process.execPath, ['--input-type=module', '-e', source], {
      cwd: new URL('..', import.meta.url), encoding: 'utf8', timeout: 30000,
      env: { ...process.env, HOME: dir, USERPROFILE: dir, NOVA_LINK_HOME: dir },
    });
    assert.equal(proc.status, 0, proc.stderr.slice(0, 800));
    const line = proc.stdout.split('\n').find(x => x.startsWith('OUT '));
    assert.ok(line, proc.stdout.slice(-500));
    const out = JSON.parse(line.slice(4));
    assert.equal(out.ok, false, 'empty verify must fail');
    assert.equal(out.verified, false);
    assert.match(String(out.error || ''), /command|cmd/i);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test('a real passing suite after an edit still clears verification (no regression)', () => {
  const dir = mkdtempSync(join(tmpdir(), 'nova-verify-ok-'));
  try {
    const testFile = join(dir, 'sample.test.js');
    writeFileSync(testFile, "import test from 'node:test';\ntest('ok', () => {});\n");
    const { result, calls } = runScript([
      { tool: 'write_file', path: join(dir, 'sample.js'), content: 'export const x = 1;\n' },
      { tool: 'verify', cmd: `node --test ${testFile}` },
      'Done — fixed and verified.',
    ]);
    assert.match(result, /fixed and verified/i, `verified work should be allowed through, got: ${result.slice(0, 200)}`);
    assert.equal(calls, 3);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});
