import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync, writeFileSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';

function runScript(code, home) {
  const r = spawnSync(process.execPath, ['--input-type=module', '-e', code], {
    cwd: new URL('..', import.meta.url), encoding: 'utf8', timeout: 60000,
    env: { ...process.env, HOME: home, USERPROFILE: home, NOVA_LINK_HOME: join(home, '.nova-cli') },
  });
  assert.equal(r.status, 0, `${r.stderr.slice(0, 1200)}\n${r.stdout.slice(-400)}`);
  return r.stdout;
}

test('experience log skips duplicate records and caps unbounded storage growth', () => {
  const home = mkdtempSync(join(tmpdir(), 'nova-exp-log-'));
  try {
    const file = join(home, '.nova-cli', 'memory', 'experience.jsonl');
    // 1) duplicate: identical content (timestamp ignored) is written once
    runScript(`
      const { logExperience } = await import('./nova-rag.mjs');
      logExperience({ source: 'pc', task: 'fix failing test', outcome: 'verified', method: 'verify', evidence: 'all pass', lesson: 'run it again' });
      logExperience({ source: 'pc', task: 'fix failing test', outcome: 'verified', method: 'verify', evidence: 'all pass', lesson: 'run it again' });
      logExperience({ source: 'pc', task: 'another task', outcome: 'failed', method: 'run_command', evidence: 'exit 1', lesson: 'switch method' });
    `, home);
    let lines = readFileSync(file, 'utf8').split('\n').filter(Boolean);
    assert.equal(lines.length, 2, 'duplicate experience row must not append twice');

    // 2) storage cap: a log grown past the cap is trimmed to the newest rows
    const seeded = [];
    for (let i = 0; i < 2050; i++) seeded.push(JSON.stringify({ ts: new Date(1700000000000 + i).toISOString(), source: 'pc', task: 'seed ' + i, outcome: 'unverified', method: '', evidence: '', lesson: '' }));
    writeFileSync(file, seeded.join('\n') + '\n');
    runScript(`
      const { logExperience } = await import('./nova-rag.mjs');
      logExperience({ source: 'pc', task: 'newest row', outcome: 'verified', method: 'verify', evidence: 'ok', lesson: 'kept' });
    `, home);
    lines = readFileSync(file, 'utf8').split('\n').filter(Boolean);
    assert.ok(lines.length <= 2000, `experience log must be capped, got ${lines.length}`);
    assert.ok(lines.length >= 1000, `trim keeps recent history, got ${lines.length}`);
    assert.match(lines[lines.length - 1], /newest row/, 'newest row survives the trim');
  } finally { rmSync(home, { recursive: true, force: true }); }
});
