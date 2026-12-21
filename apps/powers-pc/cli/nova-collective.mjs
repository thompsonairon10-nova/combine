// Collective Intelligence task ledger for Nova-Powers.
//
// Port of the Nova-Collective-Starter reference core (collective.py)
// semantics into the existing Powers runtime: create (idempotent) ->
// claim -> observe (two no-progress attempts pivot once, then block) ->
// submit -> independent verify -> done/blocked, plus stop/history.
// Storage follows existing repo primitives: atomic tmp+rename JSON
// records (nova-job-state.mjs idiom) under a spin-lock directory, an
// append-only events.jsonl log with a monotonic seq, sha256 artifact
// fingerprints, and redacted evidence only. Transport-neutral: callers
// (the existing authenticated adapters/dispatch) own identity, casing,
// cancellation of real processes, and lesson writes via hooks.
import { createHash, randomUUID } from 'node:crypto';
import {
  appendFileSync, existsSync, lstatSync, mkdirSync, readFileSync,
  readdirSync, renameSync, rmSync, writeFileSync,
} from 'node:fs';
import { join } from 'node:path';

const MAX_ARTIFACT_BYTES = 16 * 1024 * 1024;
const MAX_EVIDENCE_CHARS = 4000;

export function redactEvidence(value) {
  let s = String(value ?? '');
  s = s.replace(/NOVA1-[A-Za-z0-9_-]+/g, '[redacted pairing code]');
  s = s.replace(/sk-[A-Za-z0-9_-]{8,}/g, '[redacted]');
  s = s.replace(/((?:api[_-]?key|access[_-]?token|auth[_-]?token|token|secret|password|passwd|authorization)\s*[:=]\s*)\S+/gi, '$1[redacted]');
  s = s.replace(/Bearer\s+\S+/gi, 'Bearer [redacted]');
  return s.slice(0, MAX_EVIDENCE_CHARS);
}

export function fingerprintFile(path) {
  const st = lstatSync(path);
  if (st.isSymbolicLink()) throw new Error(`refusing symlink artifact: ${path}`);
  if (!st.isFile()) throw new Error(`artifact is not a regular file: ${path}`);
  if (st.size > MAX_ARTIFACT_BYTES) throw new Error(`artifact too large: ${path}`);
  const sha256 = createHash('sha256').update(readFileSync(path)).digest('hex');
  return { path: String(path), sha256, bytes: st.size };
}

function pidAlive(pid) {
  if (!pid || !Number.isInteger(pid)) return false;
  try { process.kill(pid, 0); return true; }
  catch (e) { return e?.code === 'EPERM'; }
}

function sleepSync(ms) {
  Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);
}

export class CollectiveLedger {
  constructor(dir, opts = {}) {
    this.dir = dir;
    this.stateFile = join(dir, 'collective-state.json');
    this.eventsFile = join(dir, 'events.jsonl');
    this.locksDir = join(dir, 'locks');
    this.onStop = typeof opts.onStop === 'function' ? opts.onStop : null;
    this.onVerified = typeof opts.onVerified === 'function' ? opts.onVerified : null;
    this.authorizedAgents = null;
    if (typeof opts.authorizedAgents === 'function') this.authorizedAgents = opts.authorizedAgents;
    else if (Array.isArray(opts.authorizedAgents)) {
      const set = new Set(opts.authorizedAgents.map(a => String(a).toLowerCase()));
      this.authorizedAgents = (agent) => set.has(String(agent).toLowerCase());
    }
    mkdirSync(this.locksDir, { recursive: true, mode: 0o700 });
  }

  _acquireGlobalLock() {
    const lockDir = join(this.dir, '.lock');
    const deadline = Date.now() + 10000;
    for (;;) {
      try {
        mkdirSync(lockDir, { mode: 0o700 });
        writeFileSync(join(lockDir, 'pid'), String(process.pid), { mode: 0o600 });
        return lockDir;
      } catch (e) {
        if (e?.code !== 'EEXIST') throw e;
        let owner = null;
        try { owner = Number(readFileSync(join(lockDir, 'pid'), 'utf8').trim()); } catch {}
        if (owner && !pidAlive(owner)) { rmSync(lockDir, { recursive: true, force: true }); continue; }
        if (Date.now() > deadline) throw new Error('collective ledger lock timeout');
        sleepSync(5);
      }
    }
  }

  _withLock(fn) {
    const lockDir = this._acquireGlobalLock();
    try { return fn(); }
    finally { rmSync(lockDir, { recursive: true, force: true }); }
  }

  _load() {
    if (!existsSync(this.stateFile)) return { seq: 0, tasks: {} };
    return JSON.parse(readFileSync(this.stateFile, 'utf8'));
  }

  _save(state) {
    mkdirSync(this.dir, { recursive: true, mode: 0o700 });
    const tmp = this.stateFile + '.' + randomUUID() + '.tmp';
    writeFileSync(tmp, JSON.stringify(state, null, 2), { mode: 0o600, flag: 'wx' });
    renameSync(tmp, this.stateFile);
  }

  _event(state, task, kind, data) {
    state.seq += 1;
    const ev = { seq: state.seq, ts: Date.now(), task: task.id, conversation: task.conversation, kind, data };
    this._save(state);
    appendFileSync(this.eventsFile, JSON.stringify(ev) + '\n', { mode: 0o600 });
    return ev;
  }

  _task(state, id) {
    const t = state.tasks[id];
    if (!t) throw new Error(`unknown task: ${id}`);
    return t;
  }

  _wsLockPath(workspace) {
    const key = createHash('sha256').update(String(workspace)).digest('hex').slice(0, 32);
    return join(this.locksDir, `ws-${key}.json`);
  }

  _acquireWorkspace(task, agent, opts = {}) {
    const workspace = opts.workspace || task.workspace || null;
    if (!workspace) return;
    const file = this._wsLockPath(workspace);
    if (existsSync(file)) {
      let held = null;
      try { held = JSON.parse(readFileSync(file, 'utf8')); } catch {}
      if (held && held.taskId !== task.id && pidAlive(held.pid)) {
        throw new Error(`workspace locked by task ${held.taskId} (agent ${held.agent})`);
      }
    }
    writeFileSync(file, JSON.stringify({
      taskId: task.id, agent, pid: opts.pid || process.pid,
      workspace: String(workspace), acquiredAt: Date.now(),
    }, null, 2), { mode: 0o600 });
    task.workspace = String(workspace);
  }

  _releaseWorkspace(taskId) {
    try {
      for (const name of readdirSync(this.locksDir)) {
        if (!name.startsWith('ws-')) continue;
        const file = join(this.locksDir, name);
        try {
          if (JSON.parse(readFileSync(file, 'utf8')).taskId === taskId) rmSync(file, { force: true });
        } catch { rmSync(file, { force: true }); }
      }
    } catch {}
  }

  _authorize(agent) {
    if (this.authorizedAgents && !this.authorizedAgents(agent)) {
      throw new Error(`agent not authorized by capability discovery: ${agent}`);
    }
  }

  create(conversation, objective, taskId = null) {
    conversation = String(conversation || '').trim();
    objective = String(objective || '').trim();
    if (!conversation || !objective) throw new Error('conversation and objective are required');
    const id = String(taskId || randomUUID());
    if (!/^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$/.test(id)) throw new Error(`invalid task id: ${id}`);
    return this._withLock(() => {
      const state = this._load();
      const old = state.tasks[id];
      if (old) {
        if (old.conversation !== conversation || old.objective !== objective) throw new Error('task ID conflict');
        return id;
      }
      const task = {
        id, conversation, objective, state: 'queued', agent: null, method: null,
        failures: 0, pivots: 0, evidence: null, result: null, artifacts: [],
        handoff: null, workspace: null, processId: null, ownerPid: null, transactionId: null,
        createdAt: Date.now(), updatedAt: Date.now(),
      };
      state.tasks[id] = task;
      this._event(state, task, 'queued', {});
      task.updatedAt = Date.now();
      this._save(state);
      return id;
    });
  }

  get(id) {
    return structuredClone(this._task(this._load(), id));
  }

  list(conversation = null) {
    const state = this._load();
    return Object.values(state.tasks)
      .filter(t => !conversation || t.conversation === conversation)
      .sort((a, b) => a.createdAt - b.createdAt)
      .map(t => structuredClone(t));
  }

  claim(taskId, agent, method, opts = {}) {
    agent = String(agent || '').trim();
    method = String(method || '').trim();
    if (!agent || !method) throw new Error('agent and method are required to claim');
    return this._withLock(() => {
      const state = this._load();
      const task = this._task(state, taskId);
      if (!['queued', 'pivot'].includes(task.state)) throw new Error(`not claimable (state=${task.state})`);
      if (task.state === 'pivot' && method === task.method) throw new Error('different method required after pivot');
      this._authorize(agent);
      this._acquireWorkspace(task, agent, opts);
      task.state = 'running';
      task.agent = agent;
      task.method = method;
      task.ownerPid = opts.pid || process.pid;
      task.processId = opts.processId || null;
      task.transactionId = opts.transactionId || task.transactionId || null;
      task.updatedAt = Date.now();
      this._event(state, task, 'claimed', { agent, method, workspace: task.workspace, processId: task.processId });
      return structuredClone(task);
    });
  }

  observe(taskId, agent, progress, evidence) {
    if (!String(evidence || '').trim()) throw new Error('evidence required');
    const redacted = redactEvidence(evidence);
    return this._withLock(() => {
      const state = this._load();
      const task = this._task(state, taskId);
      if (task.state !== 'running' || task.agent !== agent) throw new Error('not active worker');
      let n = (progress && redacted !== task.evidence) ? 0 : task.failures + 1;
      let pivots = task.pivots;
      let next = 'running';
      if (n >= 2) {
        next = pivots ? 'blocked' : 'pivot';
        pivots += 1;
        n = 0;
      }
      task.state = next;
      task.failures = n;
      task.pivots = pivots;
      task.evidence = redacted;
      task.updatedAt = Date.now();
      this._event(state, task, next, { evidence: redacted, progress: !!progress });
      if (next !== 'running') this._releaseWorkspace(task.id);
      return next;
    });
  }

  submit(taskId, agent, result, opts = {}) {
    return this._withLock(() => {
      const state = this._load();
      const task = this._task(state, taskId);
      if (task.state !== 'running' || task.agent !== agent) throw new Error('not active worker');
      const artifactPaths = [...(opts.artifacts || [])];
      if (result && typeof result === 'object' && Array.isArray(result.artifacts)) artifactPaths.push(...result.artifacts);
      const artifacts = artifactPaths.map(p => fingerprintFile(p));
      const summaryRaw = (result && typeof result === 'object')
        ? (result.summary ?? result.text ?? result.result ?? '')
        : String(result ?? '');
      task.artifacts = artifacts;
      task.result = { summary: redactEvidence(summaryRaw), artifacts };
      task.state = 'review';
      task.updatedAt = Date.now();
      this._event(state, task, 'review', { artifacts: artifacts.map(a => ({ path: a.path, sha256: a.sha256 })) });
      this._releaseWorkspace(task.id);
      return structuredClone(task);
    });
  }

  verify(taskId, reviewer, passed, evidence) {
    if (!String(evidence || '').trim()) throw new Error('evidence required');
    const redacted = redactEvidence(evidence);
    const snapshot = this._withLock(() => {
      const state = this._load();
      const task = this._task(state, taskId);
      if (task.state !== 'review') throw new Error(`not in review (state=${task.state})`);
      if (reviewer === task.agent) throw new Error('independent review required (reviewer != submitter)');
      task.state = passed ? 'done' : 'blocked';
      task.evidence = redacted;
      task.verifiedBy = reviewer;
      task.updatedAt = Date.now();
      this._event(state, task, task.state, { reviewer, passed: !!passed, evidence: redacted });
      this._releaseWorkspace(task.id);
      return structuredClone(task);
    });
    if (snapshot.state === 'done' && this.onVerified) {
      try { this.onVerified(snapshot); } catch {}
    }
    return snapshot;
  }

  stop(taskId, opts = {}) {
    const snapshot = this._withLock(() => {
      const state = this._load();
      const task = this._task(state, taskId);
      if (['done', 'blocked', 'cancelled'].includes(task.state)) return { task: structuredClone(task), stopped: false };
      task.state = 'cancelled';
      task.updatedAt = Date.now();
      this._event(state, task, 'cancelled', { reason: redactEvidence(opts.reason || '') });
      this._releaseWorkspace(task.id);
      return { task: structuredClone(task), stopped: true };
    });
    if (snapshot.stopped && this.onStop) {
      try { snapshot.stopResult = this.onStop(snapshot.task); }
      catch (e) { snapshot.stopError = String(e?.message || e); }
    }
    return snapshot;
  }

  handoff(taskId, fromAgent, payload = {}) {
    const toAgent = String(payload.toAgent || payload.agent || '').trim();
    if (!toAgent) throw new Error('handoff toAgent is required');
    return this._withLock(() => {
      const state = this._load();
      const task = this._task(state, taskId);
      if (!['running', 'review'].includes(task.state) || task.agent !== fromAgent) throw new Error('not active worker');
      this._authorize(toAgent);
      const artifacts = (payload.artifacts || []).map(p => fingerprintFile(p));
      this._releaseWorkspace(task.id);
      task.agent = toAgent;
      task.state = 'running';
      task.workspace = task.workspace || null;
      try { this._acquireWorkspace(task, toAgent, payload); }
      catch (e) { task.state = 'review'; throw e; }
      task.handoff = {
        fromAgent, toAgent, artifacts,
        remainingWork: redactEvidence(payload.remainingWork || ''),
        verificationRequirements: redactEvidence(payload.verificationRequirements || ''),
        at: Date.now(),
      };
      task.updatedAt = Date.now();
      this._event(state, task, 'handoff', {
        fromAgent, toAgent,
        artifacts: artifacts.map(a => ({ path: a.path, sha256: a.sha256 })),
        remainingWork: task.handoff.remainingWork,
        verificationRequirements: task.handoff.verificationRequirements,
      });
      return structuredClone(task);
    });
  }

  reconcile(taskId, opts = {}) {
    return this._withLock(() => {
      const state = this._load();
      const task = this._task(state, taskId);
      if (task.state !== 'running') return structuredClone(task);
      const alive = opts.ownerAlive !== undefined ? !!opts.ownerAlive : pidAlive(task.ownerPid);
      if (alive) return structuredClone(task);
      task.state = 'blocked';
      task.updatedAt = Date.now();
      this._event(state, task, 'recovered-blocked', { ownerPid: task.ownerPid, note: 'owner process gone; work not replayed' });
      this._releaseWorkspace(task.id);
      return structuredClone(task);
    });
  }

  history(conversation, after = 0) {
    if (!existsSync(this.eventsFile)) return [];
    const afterSeq = Number(after) || 0;
    const out = [];
    for (const line of readFileSync(this.eventsFile, 'utf8').split('\n')) {
      if (!line.trim()) continue;
      let ev;
      try { ev = JSON.parse(line); } catch { continue; }
      if (ev.conversation === conversation && ev.seq > afterSeq) out.push(ev);
    }
    return out.sort((a, b) => a.seq - b.seq);
  }
}

export function createCollectiveLedger(dir, opts = {}) {
  return new CollectiveLedger(dir, opts);
}
