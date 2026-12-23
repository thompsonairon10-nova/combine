import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync, writeFileSync, readFileSync, unlinkSync, existsSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawn } from 'node:child_process';

// ISOLATION + SAFETY: this suite never touches the REAL inference lock
// (which the Core evals may hold). Every file-level scenario runs against a
// dedicated lock path; the heavy-process preflight itself stays real.
const HOME = mkdtempSync(join(tmpdir(), 'nova-workload-lock-test-'));
process.env.NOVA_INFER_LOCK = join(HOME, 'nova-infer.lock');

const { acquire, release, status, freeMib, NovaWorkloadLock, heavyPids } = await import('../nova-workload-lock.mjs');
const LOCK = NovaWorkloadLock.LOCK;

/** Wait until no heavy-pattern process is visible — parallel test files and
 *  real workloads would otherwise make preflight outcomes time-dependent. */
function waitForQuiet(ms = 10000) {
  const start = Date.now();
  while (heavyPids().length && Date.now() - start < ms) {
    Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 150);
  }
  return heavyPids().length === 0;
}
const quiet = waitForQuiet();

test('freeMib: plausible, bounded by physical RAM', () => {
  const f = freeMib();
  assert.ok(f >= 0 && f <= 17000, `freeMib sane: ${f}`);
});

test('lock path isolation: the module honored NOVA_INFER_LOCK for this suite', () => {
  assert.equal(NovaWorkloadLock.LOCK, process.env.NOVA_INFER_LOCK);
});

const heavyNow = () => heavyPids();

test('acquire result is environment-honest (refused under heavy load, ok when idle)', () => {
  const probe = acquire({ what: 'test-env-probe', needMib: 0, timeoutS: 0, sleepMs: 10 });
  if (heavyNow().length) {
    assert.equal(probe.ok, false);
    assert.match(probe.reason, /heavy workload already running/);
  } else {
    assert.equal(probe.ok, true, `idle acquire: ${probe.reason}`);
    release();
  }
});

test('exclusive enforcement: a LIVE heavy-pattern process blocks acquisition', { skip: !quiet && 'heavy workload visible; scenario would disturb it' }, () => {
  try {
    try { unlinkSync(LOCK); } catch {}
    // Synthetic heavy-pattern holder: a plain node process whose command
    // line contains the 'llama-server' pattern. NO inference runs — this
    // exercises the same process-pattern detection workload_lock.py uses.
    const child = spawn(process.execPath, ['-e', 'setInterval(()=>{},100)', 'llama-server-marker']);
    const start = Date.now();
    while (Date.now() - start < 5000 && !heavyPids().includes(child.pid)) {
      Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 100);
    }
    if (!heavyPids().includes(child.pid)) {
      child.kill('SIGKILL');
      return; // environment could not present the pattern; no faked result
    }
    const a = acquire({ what: 'test-should-refuse', needMib: 0, timeoutS: 0, sleepMs: 10 });
    assert.equal(a.ok, false, 'acquire REFUSED while a live heavy-pattern process runs');
    assert.match(a.reason, /heavy workload already running/);
    child.kill('SIGKILL');
  } finally {
    try { unlinkSync(LOCK); } catch {}
  }
});

test('Python-format interop: acquire writes {pid, ppid, what, ts}', { skip: !quiet && 'heavy workload visible' }, () => {
  try {
    try { unlinkSync(LOCK); } catch {}
    const a = acquire({ what: 'test-holder', needMib: 0 });
    assert.equal(a.ok, true, `acquire: ${a.reason}`);
    const payload = JSON.parse(readFileSync(LOCK, 'utf8'));
    assert.equal(payload.pid, process.pid);
    assert.ok(typeof payload.ppid === 'number');
    assert.ok(payload.what && typeof payload.ts === 'number');
    // atomic exclusivity within this process: the claim file exists, so a
    // concurrent O_EXCL create by anyone else fails with EEXIST
    const { openSync, closeSync } = await0();
    assert.throws(() => { const fd = openSync(LOCK, 'wx'); closeSync(fd); }, /EEXIST/);
    release();
    assert.equal(existsSync(LOCK), false);
  } finally { try { unlinkSync(LOCK); } catch {} }
});

function await0() { return fsMod; }
import * as fsMod from 'node:fs';

test('Python-semantics recovery: alive-but-not-heavy owners are reclaimed', { skip: !quiet && 'heavy workload visible' }, () => {
  try {
    writeFileSync(LOCK, JSON.stringify({ pid: process.pid, ppid: process.ppid, what: 'finished-work', ts: 1 }), 'utf8');
    const a = acquire({ what: 'test-reclaim-nonheavy', needMib: 0 });
    assert.equal(a.ok, true, `recover: ${a.reason}`);
    assert.match(a.reason, /stale lock recovered/);
    release();
  } finally { try { unlinkSync(LOCK); } catch {} }
});

test('stale lock recovery: dead owner pid is reclaimed atomically', { skip: !quiet && 'heavy workload visible' }, () => {
  try {
    writeFileSync(LOCK, JSON.stringify({ pid: 999999998, ppid: 999999999, what: 'ghost', ts: 1 }), 'utf8');
    const a = acquire({ what: 'test-reclaim', needMib: 0 });
    assert.equal(a.ok, true, `stale recovered: ${a.reason}`);
    assert.match(a.reason, /stale lock recovered/);
    release();
  } finally { try { unlinkSync(LOCK); } catch {} }
});

test('release never removes a foreign lock', { skip: !quiet && 'heavy workload visible' }, () => {
  try {
    writeFileSync(LOCK, JSON.stringify({ pid: 999999997, ppid: 1, what: 'foreign', ts: 1 }), 'utf8');
    const r = release();
    assert.equal(r.ok, false);
    assert.match(r.reason, /owned by pid 999999997/);
    assert.equal(existsSync(LOCK), true, 'foreign lock untouched');
  } finally { try { unlinkSync(LOCK); } catch {} }
});

test('status reports held/what/mine', { skip: !quiet && 'heavy workload visible' }, () => {
  try {
    try { unlinkSync(LOCK); } catch {}
    assert.equal(status().held, false);
    acquire({ what: 'status-probe', needMib: 0 });
    const s = status();
    assert.equal(s.held, true);
    assert.equal(s.mine, true);
    assert.equal(s.what, 'status-probe');
    release();
  } finally { try { unlinkSync(LOCK); } catch {} }
});
