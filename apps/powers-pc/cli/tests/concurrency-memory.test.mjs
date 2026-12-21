import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync, readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawn } from 'node:child_process';

function spawnScript(code, home) {
  return new Promise((resolve) => {
    const p = spawn(process.execPath, ['--input-type=module', '-e', code], {
      cwd: new URL('..', import.meta.url),
      env: { ...process.env, HOME: home, USERPROFILE: home, NOVA_LINK_HOME: join(home, '.nova-cli') },
    });
    let err = '';
    p.stderr.on('data', d => { err += d; });
    p.on('close', (status) => resolve({ status, err }));
  });
}

const CHILD_REMEMBER = `
  const { SisterMind } = await import('./nova-mind.mjs');
  const tag = process.argv[1];
  for (let j = 0; j < 6; j++) {
    SisterMind.remember('conc:' + tag + ':' + j, 'value-' + tag + '-' + j, { tags: ['conc'] });
    await new Promise(r => setTimeout(r, 2));
  }
`;

test('concurrent remember from 8 processes loses no facts', async () => {
  const home = mkdtempSync(join(tmpdir(), 'nova-conc-facts-'));
  try {
    const procs = [];
    for (let i = 0; i < 8; i++) {
      procs.push(new Promise((resolve) => {
        const p = spawn(process.execPath, ['--input-type=module', '-e', CHILD_REMEMBER, String(i)], {
          cwd: new URL('..', import.meta.url),
          env: { ...process.env, HOME: home, USERPROFILE: home, NOVA_LINK_HOME: join(home, '.nova-cli') },
        });
        let err = ''; p.stderr.on('data', d => { err += d; });
        p.on('close', (status) => resolve({ status, err }));
      }));
    }
    const results = await Promise.all(procs);
    for (const r of results) assert.equal(r.status, 0, r.err.slice(0, 600));
    const facts = JSON.parse(readFileSync(join(home, '.nova-cli', 'memory', 'facts.json'), 'utf8'));
    const missing = [];
    for (let i = 0; i < 8; i++) for (let j = 0; j < 6; j++) {
      if (!facts[`conc:${i}:${j}`]) missing.push(`conc:${i}:${j}`);
    }
    assert.deepEqual(missing, [], `lost updates in facts.json: ${missing.length} keys missing`);
  } finally { rmSync(home, { recursive: true, force: true }); }
});

const CHILD_EXPERIENCE = `
  const { logExperience } = await import('./nova-rag.mjs');
  const tag = process.argv[1];
  for (let j = 0; j < 6; j++) {
    logExperience({ source: 'pc', task: 'concurrent task ' + tag + ' ' + j, outcome: 'verified', method: 'verify', evidence: 'ev ' + tag + ' ' + j, lesson: 'l' });
    await new Promise(r => setTimeout(r, 2));
  }
`;

test('concurrent logExperience from 6 processes keeps every row, valid JSON, no duplicate of same record', async () => {
  const home = mkdtempSync(join(tmpdir(), 'nova-conc-exp-'));
  try {
    const file = join(home, '.nova-cli', 'memory', 'experience.jsonl');
    mkdirSync(join(home, '.nova-cli', 'memory'), { recursive: true });
    // seed near the cap to exercise concurrent trimming
    const seeded = [];
    for (let i = 0; i < 1995; i++) seeded.push(JSON.stringify({ ts: new Date(1700000000000 + i).toISOString(), source: 'pc', task: 'seed ' + i, outcome: 'unverified', method: '', evidence: '', lesson: '' }));
    writeFileSync(file, seeded.join('\n') + '\n');
    const procs = [];
    for (let i = 0; i < 6; i++) {
      procs.push(new Promise((resolve) => {
        const p = spawn(process.execPath, ['--input-type=module', '-e', CHILD_EXPERIENCE, String(i)], {
          cwd: new URL('..', import.meta.url),
          env: { ...process.env, HOME: home, USERPROFILE: home, NOVA_LINK_HOME: join(home, '.nova-cli') },
        });
        let err = ''; p.stderr.on('data', d => { err += d; });
        p.on('close', (status) => resolve({ status, err }));
      }));
    }
    const results = await Promise.all(procs);
    for (const r of results) assert.equal(r.status, 0, r.err.slice(0, 600));
    const lines = readFileSync(file, 'utf8').split('\n').filter(Boolean);
    assert.ok(lines.length <= 2000, `cap must hold under concurrency, got ${lines.length}`);
    const parsed = lines.map(l => JSON.parse(l)); // throws on torn/corrupt lines
    const tasks = new Set(parsed.map(r => r.task));
    const missing = [];
    for (let i = 0; i < 6; i++) for (let j = 0; j < 6; j++) {
      if (!tasks.has(`concurrent task ${i} ${j}`)) missing.push(`${i}:${j}`);
    }
    assert.deepEqual(missing, [], `rows lost during concurrent append/trim: ${missing.length}`);

    // Same record logged by 4 processes concurrently must appear once.
    const before = parsed.length;
    await Promise.all([0, 1, 2, 3].map((i) => spawnScript(`
      const { logExperience } = await import('./nova-rag.mjs');
      logExperience({ source: 'pc', task: 'same concurrent record xyz', outcome: 'verified', method: 'm', evidence: 'e', lesson: 'l' });
    `, home)));
    const after = readFileSync(file, 'utf8').split('\n').filter(Boolean).map(l => JSON.parse(l));
    assert.equal(after.filter(r => r.task === 'same concurrent record xyz').length, 1, 'duplicate row written by concurrent processes');
    assert.ok(after.length <= before + 1, 'only one copy appended');
  } finally { rmSync(home, { recursive: true, force: true }); }
});

test('an old lock with a living owner cannot be stolen', async () => {
  const home = mkdtempSync(join(tmpdir(), 'nova-lock-age-'));
  try {
    const result = await spawnScript(`
      import fs from 'node:fs';
      import assert from 'node:assert/strict';
      const { withStoreLock } = await import('./nova-mind.mjs');
      withStoreLock('facts', () => {
        const lock = process.env.NOVA_LINK_HOME + '/memory/.facts.lock';
        fs.utimesSync(lock, 1, 1);
        assert.throws(() => withStoreLock('facts', () => {}, { timeoutMs: 10 }), /lock timeout/);
      });
    `, home);
    assert.equal(result.status, 0, result.err);
  } finally { rmSync(home, { recursive: true, force: true }); }
});

test('overlapping phone imports keep separate payloads and commit under the facts lock', async () => {
  const home = mkdtempSync(join(tmpdir(), 'nova-import-'));
  try {
    const result = await spawnScript(`
      import fs from 'node:fs';
      import cp from 'node:child_process';
      import { syncBuiltinESMExports } from 'node:module';
      import assert from 'node:assert/strict';
      const dir = process.env.NOVA_LINK_HOME + '/memory';
      fs.mkdirSync(dir, {recursive:true});
      let pulls = 0, locked = 0;
      cp.execFile = (_, args, opts, done) => {
        assert.equal(args[0], 'pull');
        fs.writeFileSync(args.at(-1), JSON.stringify({facts:[{key:'item'+(++pulls),value:pulls}]}));
        done(null, '', '');
      };
      const rename = fs.renameSync;
      fs.renameSync = (src, dest) => {
        if (dest === dir+'/facts.json' && fs.existsSync(dir+'/.facts.lock')) locked++;
        return rename(src, dest);
      };
      syncBuiltinESMExports();
      const { SisterMind } = await import('./nova-mind.mjs');
      await Promise.all([SisterMind.importFromPhone(), SisterMind.importFromPhone()]);
      assert.deepEqual(Object.keys(JSON.parse(fs.readFileSync(dir+'/facts.json'))).sort(), ['item1','item2']);
      assert.equal(locked, 2);
    `, home);
    assert.equal(result.status, 0, result.err);
  } finally { rmSync(home, { recursive: true, force: true }); }
});
