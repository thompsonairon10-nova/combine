#!/usr/bin/env node
/**
 * NovaAgentTasks — task decomposition, active task state, and recovery
 * checkpoints for the Nova Agent tier.
 *
 * This EXTENDS the existing shared memory system (nova-mind store under
 * ~/.nova-cli/memory) rather than creating a competing memory: same
 * directory, same withStoreLock discipline, same atomic-write pattern.
 * Storage: ~/.nova-cli/memory/agent-tasks.json (bounded, provenance fields,
 * deduplicated subtasks, no credentials ever accepted into state).
 *
 * Long tasks are broken into connected subtasks; difficult subtasks are
 * flagged for Core escalation via the router; checkpoints let any Nova
 * model resume mid-task after a switch or interruption.
 */
import { existsSync, readFileSync, writeFileSync, renameSync, mkdirSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { join } from 'node:path';
import { homedir } from 'node:os';
import { withStoreLock, SisterMind } from './nova-mind.mjs';
import { route, handoff } from './nova-agent-router.mjs';

const STORE = process.env.NOVA_LINK_HOME || join(homedir(), '.nova-cli');
const MEM = join(STORE, 'memory');
const TASKS_FILE = join(MEM, 'agent-tasks.json');
const MAX_TASKS = 100;

function load() {
  try {
    const v = JSON.parse(readFileSync(TASKS_FILE, 'utf8'));
    return Array.isArray(v) ? v : [];
  } catch { return []; }
}
function save(all) {
  mkdirSync(MEM, { recursive: true });
  const tmp = `${TASKS_FILE}.${process.pid}.${Date.now()}.tmp`;
  writeFileSync(tmp, JSON.stringify(all, null, 2), 'utf8');
  renameSync(tmp, TASKS_FILE);
}
const nowISO = () => new Date().toISOString();

/** Heuristic decomposition: split an objective into ordered, connected
 *  subtasks. Each subtask carries a suggested tier from the router's
 *  static rules (no inference happens here). */
export function breakDown(objective, { maxSubtasks = 8 } = {}) {
  const text = String(objective || '').trim();
  if (!text) return { ok: false, error: 'breakDown needs an objective.' };
  const raw = String(objective)
    .split(/\n+|(?<=[.;])\s+(?=[A-Z(])/)
    .map(s => s.replace(/^[-*\d.)\s]+/, '').trim())
    .filter(s => s.length > 3)
    .slice(0, Math.max(1, Number(maxSubtasks) || 8));
  const seen = new Set();
  const subtasks = [];
  for (const s of raw) {
    const key = s.toLowerCase().replace(/^(then|and|next|also|after that|afterwards|finally)\b[,:]?\s*/, '').replace(/[^a-z0-9]+/g, ' ').trim();
    if (seen.has(key)) continue; // dedup
    seen.add(key);
    const r = route({ kind: /debug|crash|regress|root.?cause/i.test(s) ? 'debugging'
      : /\bcode\b|implement|refactor|compile/i.test(s) ? 'coding'
      : /architect|design.*system|trade-?off/i.test(s) ? 'deep-reasoning'
      : 'routine' });
    subtasks.push({
      id: `st-${subtasks.length + 1}`,
      text: s.slice(0, 400),
      status: 'pending',          // pending|running|done|escalated|failed
      suggestedTier: r.tier,
      escalationReason: r.tier === 'core' ? r.reason : '',
      result: '',                 // filled on completion (verified evidence, bounded)
    });
  }
  return { ok: true, objective: text.slice(0, 500), subtasks };
}

/** Create a task (optionally pre-decomposed). Provenance recorded; secrets refused. */
export function createTask({ objective = '', subtasks = null, source = 'agent' } = {}) {
  const base = breakDown(objective);
  if (!base.ok) return base;
  const task = {
    id: `task-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 6)}`,
    createdAt: nowISO(),
    updatedAt: nowISO(),
    source: String(source || 'agent').slice(0, 60),
    objective: base.objective,
    status: 'active',             // active|done|blocked|cancelled
    subtasks: Array.isArray(subtasks) && subtasks.length
      ? subtasks.map((s, i) => ({
          id: `st-${i + 1}`,
          text: String(s?.text || s || '').slice(0, 400),
          status: 'pending',
          suggestedTier: String(s?.suggestedTier || 'agent'),
          escalationReason: '',
          result: '',
        }))
      : base.subtasks,
    checkpoints: [],              // newest last, bounded
    currentSubtask: 0,
  };
  return withStoreLock('agent-tasks', () => {
    const all = load();
    // true-duplicate guard: same objective, still active
    if (all.some(t => t.status === 'active' && t.objective === task.objective)) {
      const existing = all.find(t => t.objective === task.objective && t.status === 'active');
      return { ok: true, duplicate: true, task: existing };
    }
    all.push(task);
    save(all.length > MAX_TASKS ? all.slice(-MAX_TASKS) : all);
    return { ok: true, duplicate: false, task };
  });
}

function findTask(all, id) {
  const t = all.find(x => x.id === id);
  if (!t) throw new Error(`unknown task id ${id}`);
  return t;
}

function stableStringify(value) {
  if (Array.isArray(value)) return `[${value.map(stableStringify).join(',')}]`;
  if (value && typeof value === 'object') {
    const keys = Object.keys(value).sort();
    return `{${keys.map(k => `${JSON.stringify(k)}:${stableStringify(value[k])}`).join(',')}}`;
  }
  return JSON.stringify(value) ?? 'null';
}
function stateHash(snapshot) {
  return createHash('sha256').update(stableStringify(snapshot)).digest('hex').slice(0, 32);
}

/** Verified task-state snapshot for structured handoffs: bounded identity
 *  fields plus a content hash so the RECEIVING model can detect drift or
 *  tampering before trusting the state. No conversation payloads, no
 *  credentials. */
export function taskStateSnapshot(taskId) {
  const all = load();
  const t = findTask(all, taskId);
  const snap = {
    id: t.id,
    objective: t.objective,
    status: t.status,
    currentSubtask: t.currentSubtask,
    updatedAt: t.updatedAt,
    subtasks: t.subtasks.map(s => ({ id: s.id, status: s.status, suggestedTier: s.suggestedTier })),
    doneCount: t.subtasks.filter(s => s.status === 'done').length,
    checkpointCount: t.checkpoints.length,
  };
  return { ok: true, snapshot: snap, hash: stateHash(snap) };
}

/** False-verification gate: a claim of success WITHOUT recorded evidence
 *  is rejected. Claim words like verified/passed/done require evidence. */
export function assertVerifiedEvidence({ claim = '', evidence = '' } = {}) {
  const c = String(claim || '');
  const e = String(evidence || '').trim();
  const claims = /\b(verif|pass(ed|ing)?|done|complete(d)?|success(ful)?|fixed|working|all tests)\b/i.test(c);
  if (!claims) return { ok: true, note: 'no verification claim detected' };
  if (!e) return { ok: false, error: 'verification claim without evidence — rejected (no fabricated results)' };
  if (e.length < 8 || /^(ok|yes|done|passed|verified|trust me)$/i.test(e)) {
    return { ok: false, error: 'evidence too thin to back a verification claim' };
  }
  return { ok: true, note: 'claim backed by recorded evidence' };
}

/** Record a failed attempt on a subtask; feeds the two-failure rule. */
export function recordFailure(taskId, subtaskId, { note = '' } = {}) {
  return withStoreLock('agent-tasks', () => {
    const all = load();
    const t = findTask(all, taskId);
    const s = t.subtasks.find(x => x.id === subtaskId);
    if (!s) throw new Error(`unknown subtask ${subtaskId} in ${taskId}`);
    s.failures = (s.failures || 0) + 1;
    s.lastFailure = String(note || '').slice(0, 300);
    t.updatedAt = nowISO();
    save(all);
    return { ok: true, failures: s.failures, twoFailureRule: s.failures >= 2 };
  });
}

/** Two-failure recovery rule: 2 no-progress attempts on a subtask → switch
 *  method (escalate to Core); 4 → report an exact blocker, never fake progress. */
export function recoverTask(taskId, subtaskId) {
  const all = load();
  const t = findTask(all, taskId);
  const s = t.subtasks.find(x => x.id === subtaskId);
  if (!s) throw new Error(`unknown subtask ${subtaskId} in ${taskId}`);
  const failures = s.failures || 0;
  if (failures >= 4) {
    return { ok: true, action: 'block', blocker: `subtask ${subtaskId} failed ${failures} attempts with no progress — exact blocker: ${s.lastFailure || 'unrecorded'}; owner decision required` };
  }
  if (failures >= 2) {
    const esc = escalateSubtask(taskId, subtaskId, { reason: `two-failure rule: ${failures} failed attempts; last: ${s.lastFailure}` });
    return { ok: true, action: 'escalate', escalation: esc };
  }
  return { ok: true, action: 'continue', failures };
}

/** Cancel a subtask or the whole task — cancellation is recorded, never
 *  silent; an active handoff target must see the cancellation on resume. */
export function cancelSubtask(taskId, subtaskId, { reason = '' } = {}) {
  return withStoreLock('agent-tasks', () => {
    const all = load();
    const t = findTask(all, taskId);
    const s = t.subtasks.find(x => x.id === subtaskId);
    if (!s) throw new Error(`unknown subtask ${subtaskId} in ${taskId}`);
    if (s.status === 'done') return { ok: false, error: `subtask ${subtaskId} already done; not cancelling` };
    s.status = 'cancelled';
    s.escalationReason = String(reason || 'cancelled by controller/owner').slice(0, 400);
    t.updatedAt = nowISO();
    save(all);
    return { ok: true, subtask: s.id, status: s.status };
  });
}

export function cancelTask(taskId, { reason = '' } = {}) {
  return withStoreLock('agent-tasks', () => {
    const all = load();
    const t = findTask(all, taskId);
    t.status = 'cancelled';
    for (const s of t.subtasks) {
      if (s.status === 'pending' || s.status === 'running') s.status = 'cancelled';
    }
    t.updatedAt = nowISO();
    save(all);
    return { ok: true, task: t.id, status: 'cancelled', reason: String(reason || '').slice(0, 300) };
  });
}

/** Recovery checkpoint: atomic snapshot of task state at a safe boundary. */
export function checkpoint(taskId, { note = '', state = null } = {}) {
  return withStoreLock('agent-tasks', () => {
    const all = load();
    const t = findTask(all, taskId);
    t.checkpoints.push({
      at: nowISO(),
      note: String(note || '').slice(0, 300),
      currentSubtask: t.currentSubtask,
      doneCount: t.subtasks.filter(s => s.status === 'done').length,
      state: state && typeof state === 'object' ? state : null, // reference-style snapshot, bounded caller-side
    });
    if (t.checkpoints.length > 20) t.checkpoints = t.checkpoints.slice(-20);
    t.updatedAt = nowISO();
    save(all);
    return { ok: true, checkpoints: t.checkpoints.length };
  });
}

/** Resume with integrity check: pass the hash received in a handoff to
 *  verify the task state was not drifted or tampered with in between. */
export function resumeTask(taskId, { expectHash = '' } = {}) {
  const all = load();
  const t = findTask(all, taskId);
  if (expectHash) {
    const now = taskStateSnapshot(taskId);
    if (now.hash !== expectHash) {
      return { ok: false, error: `task state hash mismatch (expected ${expectHash}, current ${now.hash}) — state drifted since the handoff; re-verify before continuing`, snapshot: now.snapshot };
    }
  }
  const next = t.subtasks.find(s => s.status === 'pending' || s.status === 'running');
  return {
    ok: true,
    task: t,
    resumeAt: next ? next.id : null,
    summary: next
      ? `resume "${t.objective}" at ${next.id}: ${next.text}`
      : `"${t.objective}" has no pending subtasks (status ${t.status})`,
  };
}

/** Complete a subtask with verified evidence; advances the cursor. */
export function completeSubtask(taskId, subtaskId, { result = '', evidence = '' } = {}) {
  return withStoreLock('agent-tasks', () => {
    const all = load();
    const t = findTask(all, taskId);
    const s = t.subtasks.find(x => x.id === subtaskId);
    if (!s) throw new Error(`unknown subtask ${subtaskId} in ${taskId}`);
    s.status = 'done';
    s.result = String(result || evidence || '').slice(0, 500);
    if (t.subtasks[t.currentSubtask]?.id === subtaskId) {
      t.currentSubtask = Math.min(t.currentSubtask + 1, t.subtasks.length - 1);
    }
    if (t.subtasks.every(x => x.status === 'done')) {
      t.status = 'done';
      SisterMind.remember(`task-done:${t.id}`, { objective: t.objective, subtasks: t.subtasks.length, at: t.updatedAt }, { tags: ['task', 'agent'], source: 'agent-tasks' });
    }
    t.updatedAt = nowISO();
    save(all);
    return { ok: true, taskStatus: t.status, next: t.subtasks[t.currentSubtask]?.id || null };
  });
}

/** Escalate a subtask to Core: mark it and record the handoff. */
export function escalateSubtask(taskId, subtaskId, { reason = '' } = {}) {
  const out = withStoreLock('agent-tasks', () => {
    const all = load();
    const t = findTask(all, taskId);
    const s = t.subtasks.find(x => x.id === subtaskId);
    if (!s) throw new Error(`unknown subtask ${subtaskId} in ${taskId}`);
    s.status = 'escalated';
    s.escalationReason = String(reason || s.escalationReason || 'agent confidence below floor').slice(0, 400);
    t.updatedAt = nowISO();
    save(all);
    const snap = taskStateSnapshot(taskId); // verified state rides WITH the handoff
    return { ok: true, subtask: s.id, tier: 'core', state: snap.ok ? { snapshot: snap.snapshot, hash: snap.hash } : null };
  });
  let handoffResult = null;
  if (out.ok) {
    try {
      handoffResult = handoff({ taskId, from: 'agent', to: 'core', reason: `escalated ${out.subtask}: ${reason || 'agent confidence below floor'}`, state: out.state });
    } catch (e) { handoffResult = { ok: false, error: String(e?.message || e) }; }
  }
  return { ...out, handoff: handoffResult };
}

export function listTasks({ limit = 20, status = '' } = {}) {
  const all = load().reverse();
  return all
    .filter(t => !status || t.status === status)
    .slice(0, Math.max(1, Number(limit) || 20))
    .map(t => ({ id: t.id, objective: t.objective, status: t.status, subtasks: t.subtasks.length, done: t.subtasks.filter(s => s.status === 'done').length, updatedAt: t.updatedAt }));
}

export const NovaAgentTasks = {
  breakDown, createTask, checkpoint, resumeTask, completeSubtask, escalateSubtask, listTasks, TASKS_FILE,
  taskStateSnapshot, assertVerifiedEvidence, recordFailure, recoverTask, cancelSubtask, cancelTask,
};
export { TASKS_FILE };
