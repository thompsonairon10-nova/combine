// Offline microbenchmark of the recovery tracker. No services are started.
import { execFileSync } from 'node:child_process';
import { mkdtempSync, writeFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { performance } from 'node:perf_hooks';
const baseline = process.argv[2];
if (!/^[a-f0-9]{7,40}$/i.test(baseline || '')) throw Error('Pass the baseline commit hash.');
const dir = mkdtempSync(join(tmpdir(), 'nova-recovery-bench-'));
try {
  const oldFile = join(dir, 'baseline.mjs');
  writeFileSync(oldFile, execFileSync('git', ['show', baseline + ':nova-recovery.mjs']));
  const old = await import(pathToFileURL(oldFile));
  const current = await import('../nova-recovery.mjs');
  const fail = { ok: false, error: 'test failure' };
  const action = { tool: 'run_command', cmd: 'test' };
  function run(mod) {
    const start = performance.now();
    for (let i = 0; i < 100000; i++) {
      const tracker = mod.createRecoveryTracker();
      mod.noteAttempt(tracker, action, fail);
      mod.noteAttempt(tracker, action, fail);
    }
    return performance.now() - start;
  }
  run(old); run(current);
  const samples = { baseline: [], current: [] };
  for (let i = 0; i < 7; i++) {
    if (i % 2) { samples.current.push(run(current)); samples.baseline.push(run(old)); }
    else { samples.baseline.push(run(old)); samples.current.push(run(current)); }
  }
  const median = a => Number(a.sort((x,y) => x-y)[Math.floor(a.length/2)].toFixed(2));
  console.log(JSON.stringify({ baseline, iterations: 100000, samples: 7,
    medianMs: { baseline: median(samples.baseline), current: median(samples.current) },
    rssMiB: Number((process.memoryUsage().rss / 1048576).toFixed(1)) }, null, 2));
} finally { rmSync(dir, { recursive: true, force: true }); }
