#!/usr/bin/env node
/**
 * NovaAgentRouter — model routing control plane for the Nova fleet.
 *
 * One Nova identity, three model tiers, ONE worker (Nova-Powers):
 *   agent  — lightweight 1.5B-class execution/automation/tool-calling model
 *   core   — 79.67B Qwen3-Coder-Next deep reasoning, coding, debugging
 *   audio  — future voice/listening tier (recorded, NOT provisioned)
 *
 * This module is the CONTROL PLANE only: it decides where a task runs,
 * records structured handoffs into the shared memory store, and enforces
 * exclusive inference scheduling. It never loads a model, spawns a server,
 * or downloads anything — heavy work goes through the existing workload
 * lock (training/workload_lock.py, /tmp/nova-infer.lock).
 *
 * Constraints honored here: no paid services, no pairing changes, no new
 * workers, no credentials in memory, model-specific inference caches stay
 * with each engine (never in shared memory).
 */
import { existsSync, readFileSync, writeFileSync, renameSync, mkdirSync } from 'node:fs';
import { join } from 'node:path';
import { homedir } from 'node:os';
import { SisterMind, withStoreLock } from './nova-mind.mjs';

const STORE = process.env.NOVA_LINK_HOME || join(homedir(), '.nova-cli');
const MEM = join(STORE, 'memory');
const HANDOFF_FILE = join(MEM, 'agent-handoffs.json');
const INFER_LOCK = process.env.NOVA_INFER_LOCK || '/tmp/nova-infer.lock';

/** Tier registry. Endpoint/config is environment-overridable; nothing here
 *  starts or stops servers — the existing daemons own that. */
const TIERS = {
  agent: {
    id: 'agent',
    role: 'execution, automation, planning, tool-calling',
    model: process.env.NOVA_AGENT_MODEL || 'qwen3-1.7b-q4_k_m (pending download — blocked during Core evals)',
    endpoint: process.env.NOVA_AGENT_ENDPOINT || '',
    status: existsSync(join(STORE, 'agent-model.json')) ? 'registered' : 'pending-download',
    handles: ['routine', 'tool-call', 'automation', 'planning', 'phone', 'summarize'],
  },
  core: {
    id: 'core',
    role: 'deep reasoning, coding, debugging',
    model: 'Qwen3-Coder-Next IQ2_XXS (79.67B, verified SHA-256)',
    endpoint: process.env.NOVA_CORE_ENDPOINT || 'http://127.0.0.1:8010',
    status: 'active',
    handles: ['deep-reasoning', 'coding', 'debugging', 'architecture', 'repair'],
  },
  audio: {
    id: 'audio',
    role: 'voice and listening (future tier)',
    model: 'not provisioned',
    endpoint: '',
    status: 'future',
    handles: [],
  },
};

/** Task kinds the 1.5B agent must NOT keep when confidence is low. */
const CORE_KINDS = new Set(TIERS.core.handles);

export function inferLockStatus() {
  // Read-only peek at the exclusive inference lock. We never take or break
  // the lock from here — heavy runners own it (two-failure rule preserved).
  try {
    const raw = readFileSync(INFER_LOCK, 'utf8').trim();
    const pid = Number(raw);
    if (!Number.isSafeInteger(pid) || pid <= 0) return { held: false };
    try { process.kill(pid, 0); return { held: true, pid, alive: true }; }
    catch (err) { return { held: err?.code === 'ESRCH' ? false : true, pid, alive: false }; }
  } catch { return { held: false }; }
}

/** Route a task to a tier.
 *  inputs: kind (task kind), complexity ('low'|'medium'|'high'),
 *          confidence (0..1, agent self-assessment or heuristic),
 *          forced (explicit tier override — owner instruction wins). */
export function route({ kind = 'routine', complexity = 'low', confidence = 0.9, forced = '' } = {}) {
  const want = String(forced || '').toLowerCase();
  if (want && TIERS[want]) {
    if (want === 'audio') return { ok: false, error: 'audio tier is not provisioned (future model)' };
    return { ok: true, tier: want, reason: 'owner-forced', ...snapshot(want) };
  }
  if (TIERS.audio.handles.includes(String(kind)) && want !== 'core') {
    return { ok: false, error: 'audio tier is not provisioned (future model)' };
  }
  if (CORE_KINDS.has(String(kind)) || complexity === 'high' || Number(confidence) < 0.6) {
    return { ok: true, tier: 'core', reason: CORE_KINDS.has(String(kind))
      ? `kind "${kind}" is a Core kind`
      : complexity === 'high' ? 'high complexity' : `confidence ${Number(confidence).toFixed(2)} below 0.6 escalation floor`,
      ...snapshot('core') };
  }
  return { ok: true, tier: 'agent', reason: 'routine task within agent capability', ...snapshot('agent') };
}

function snapshot(tier) {
  const t = TIERS[tier];
  return { model: t.model, endpoint: t.endpoint, status: t.status };
}

/** Structured handoff: Agent→Core or Core→Agent, with task continuity.
 *  Written atomically under the shared store lock; identity fields only —
 *  no conversation blobs, no credentials, no inference caches. */
export function handoff({ taskId = '', from = 'agent', to = 'core', reason = '', state = null } = {}) {
  if (!TIERS[from] || !TIERS[to] || from === to) {
    return { ok: false, error: `handoff needs two different known tiers (got ${from} → ${to})` };
  }
  if (to === 'audio') return { ok: false, error: 'audio tier is not provisioned (future model)' };
  const record = {
    id: `ho-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 6)}`,
    at: new Date().toISOString(),
    taskId: String(taskId || '').slice(0, 120),
    from, to,
    reason: String(reason || '').slice(0, 400),
    state: state && typeof state === 'object' ? state : null, // caller-owned snapshot (task-state reference, not payload dump)
  };
  return withStoreLock('agent-handoffs', () => {
    let all = [];
    try { all = JSON.parse(readFileSync(HANDOFF_FILE, 'utf8')); } catch {}
    if (!Array.isArray(all)) all = [];
    all.push(record);
    // bounded: newest 200 kept, oldest pruned (same discipline as experience store)
    if (all.length > 200) all = all.slice(-200);
    const tmp = `${HANDOFF_FILE}.${process.pid}.${Date.now()}.tmp`;
    mkdirSync(MEM, { recursive: true });
    writeFileSync(tmp, JSON.stringify(all, null, 2), 'utf8');
    renameSync(tmp, HANDOFF_FILE);
    SisterMind.remember(`handoff:${record.id}`,
      { taskId: record.taskId, from, to, reason: record.reason },
      { tags: ['handoff', 'agent', to], source: 'router' });
    return { ok: true, handoff: record };
  });
}

/** Whether a tier can accept work right now (exclusive scheduling view).
 *  core busy = inference lock held by a live heavy process → queue, don't compete. */
export function availability() {
  const lock = inferLockStatus();
  return {
    agent: { ...snapshot('agent'), ready: TIERS.agent.status === 'registered', note: TIERS.agent.status === 'pending-download' ? 'checkpoint download deferred until Core evals release the machine' : '' },
    core: { ...snapshot('core'), ready: true, busy: lock.held && lock.alive, lockedBy: lock.alive ? lock.pid : null },
    audio: { ...snapshot('audio'), ready: false },
  };
}

export const NovaAgentRouter = { TIERS, route, handoff, availability, inferLockStatus };
