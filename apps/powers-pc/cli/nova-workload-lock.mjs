#!/usr/bin/env node
/**
 * NovaWorkloadLock — JS twin of NovaCore90B/training/workload_lock.py.
 *
 * Enforces EXCLUSIVE inference scheduling through ATOMIC LOCK ACQUISITION
 * (O_EXCL create), not a read-only busy check. The two implementations
 * share the same lock file (/tmp/nova-infer.lock) and the same JSON
 * payload shape ({pid, ppid, what, ts}), so Python runners and the Node
 * CLI/Agent tier serialize against each other.
 *
 * Semantics copied from the Python owner of the format:
 *  - preflight refuses when a live heavy process exists or free memory
 *    (vm_stat free+inactive+purgeable, physmem-bounded) is below need
 *  - a lock is stale only when BOTH the owner pid and its parent shell
 *    are dead, or neither is a heavy workload
 *  - release only removes the lock when we own it
 * macOS thermal protections are never bypassed; this module only serializes.
 */
import { openSync, writeFileSync, closeSync, readFileSync, unlinkSync, existsSync } from 'node:fs';
import { execFileSync } from 'node:child_process';

const LOCK = process.env.NOVA_INFER_LOCK || '/tmp/nova-infer.lock';
const HEAVY_PATTERNS = ['llama-server', 'llama-bench', 'llama-cli',
  'llama-perplexity', 'llama-lookup', 'llama-speculative'];
const MIN_FREE_MIB = 6000;

function pidAlive(pid) {
  try { process.kill(pid, 0); return true; }
  catch (err) { return err?.code === 'EPERM'; }
}

function ancestors() {
  // self + parent chain: a scanner whose own command line merely MENTIONS a
  // heavy pattern must never count itself as heavy
  const out = new Set();
  let pid = process.pid;
  for (let i = 0; i < 4 && pid > 1; i++) {
    out.add(pid);
    try {
      pid = Number(execFileSync('ps', ['-o', 'ppid=', '-p', String(pid)], { encoding: 'utf8', timeout: 5000 }).trim());
    } catch { break; }
  }
  return out;
}

function heavyPids() {
  try {
    const out = execFileSync('ps', ['-axww', '-o', 'pid=,command='], { encoding: 'utf8', timeout: 15000 });
    const own = ancestors();
    const pids = [];
    for (const line of out.split('\n')) {
      const m = line.trim().match(/^(\d+)\s+(.*)$/);
      if (!m) continue;
      const pid = Number(m[1]);
      if (own.has(pid)) continue; // never match our own command line
      const cmd = m[2];
      if (HEAVY_PATTERNS.some(p => cmd.includes(p))) pids.push(pid);
    }
    return [...new Set(pids)];
  } catch { return []; }
}

/** Reclaimable RAM in MiB: vm_stat free+inactive+purgeable, bounded by
 *  physical memory (the Python implementation's cross-check). */
export function freeMib() {
  let pages = 0;
  try {
    const vm = execFileSync('vm_stat', [], { encoding: 'utf8', timeout: 15000 });
    for (const label of ['Pages free', 'Pages inactive', 'Pages purgeable']) {
      const line = vm.split('\n').find(l => l.startsWith(label));
      if (line) {
        const n = parseInt(line.split(':')[1]?.trim().replace(/\./g, ''), 10);
        if (Number.isFinite(n)) pages += n;
      }
    }
  } catch { return 0; }
  let physMib = 0;
  try { physMib = Math.floor(parseInt(execFileSync('sysctl', ['-n', 'hw.memsize'], { encoding: 'utf8', timeout: 10000 }).trim(), 10) / 1024 / 1024); } catch {}
  const pageMib = Math.floor((pages * 16) / 1024); // 16 KiB pages
  return physMib ? Math.min(pageMib, physMib) : pageMib;
}

export function preflight(needMib = MIN_FREE_MIB) {
  const heavy = heavyPids();
  if (heavy.length) return { ok: false, reason: `heavy workload already running: pid ${heavy[0]}` };
  const f = freeMib();
  if (f < needMib) return { ok: false, reason: `free memory ${f} MiB < required ${needMib} MiB` };
  return { ok: true, reason: `preflight ok (free ${f} MiB)` };
}

function readLock() {
  try { return JSON.parse(readFileSync(LOCK, 'utf8')); } catch { return null; }
}

function lockIsStale(data) {
  // stale only when neither owner nor parent shell lives, or when neither
  // is a heavy workload (mirrors workload_lock.py)
  const candidates = [data?.pid, data?.ppid].filter(p => Number.isSafeInteger(p) && p > 0);
  const alive = candidates.filter(pidAlive);
  if (!alive.length) return true;
  return !alive.some(pid => heavyPids().includes(pid));
}

/** Atomic acquire: O_EXCL create fails if another process claimed first.
 *  Waits up to timeoutS. Returns { ok, reason, waitedMs }. */
export function acquire({ what = 'nova-agent inference', timeoutS = 0, needMib = MIN_FREE_MIB, sleepMs = 500 } = {}) {
  const started = Date.now();
  const deadline = started + Math.max(0, Number(timeoutS) * 1000);
  for (;;) {
    let ok = true;
    let reason = '';
    const pre = preflight(needMib);
    if (!pre.ok) { ok = false; reason = pre.reason; }
    if (ok && existsSync(LOCK)) {
      const data = readLock();
      if (data && lockIsStale(data)) {
        try { unlinkSync(LOCK); } catch {} // recovered stale lock
        reason = `stale lock recovered (owner pid ${data?.pid})`;
      } else {
        ok = false;
        reason = data ? `lock held by pids ${[data.pid, data.ppid].filter(Boolean)} (${data.what || '?'})` : 'lock file present (unreadable)';
      }
    }
    if (ok) {
      // atomic claim, JSON payload matching the Python runner format
      let fd = -1;
      try {
        fd = openSync(LOCK, 'wx'); // O_WRONLY|O_CREAT|O_EXCL
        writeFileSync(fd, JSON.stringify({ pid: process.pid, ppid: process.ppid, what, ts: Date.now() / 1000 }));
        closeSync(fd);
        return { ok: true, reason: reason || 'acquired', waitedMs: Date.now() - started };
      } catch (err) {
        if (fd >= 0) { try { closeSync(fd); } catch {} }
        if (err?.code !== 'EEXIST') return { ok: false, reason: `acquire failed: ${err?.message || err}` };
        ok = false; reason = 'lost atomic claim race; retrying';
      }
    }
    if (Date.now() >= deadline) return { ok: false, reason, waitedMs: Date.now() - started };
    const until = Math.min(sleepMs, Math.max(0, deadline - Date.now()));
    Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, until);
  }
}

/** Release ONLY our own claim. A foreign or already-gone lock is left alone. */
export function release() {
  const data = readLock();
  if (!data) return { ok: false, reason: 'no lock to release' };
  if (Number(data.pid) !== process.pid) return { ok: false, reason: `lock owned by pid ${data.pid}, not ${process.pid}` };
  try { unlinkSync(LOCK); return { ok: true }; }
  catch (err) { return { ok: false, reason: err?.message || String(err) }; }
}

export function status() {
  if (!existsSync(LOCK)) return { held: false };
  const data = readLock();
  if (!data) return { held: true, readable: false };
  return {
    held: true,
    pid: data.pid, ppid: data.ppid, what: data.what, ts: data.ts,
    stale: lockIsStale(data),
    mine: Number(data.pid) === process.pid,
  };
}

export const NovaWorkloadLock = { LOCK, HEAVY_PATTERNS, MIN_FREE_MIB, acquire, release, status, preflight, freeMib, heavyPids };
export { heavyPids };
