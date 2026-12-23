#!/usr/bin/env node
/**
 * NovaAgentBridge — wires the Agent tier (router, task decomposition,
 * handoffs, workload lock) into the existing CLI and phone integration as
 * ONE tool: `agent`.
 *
 * Everything flows through SisterMind shared memory (single memory system;
 * task and handoff records mirror as facts, and the phone sees them via
 * the existing shared-brain sync — no new pairing, no new worker, no
 * duplicate memory). Actions are bounded, provenance-stamped, and refuse
 * credentials. Heavy inference is ONLY ever started through the atomic
 * workload lock, which is shared with the Python runners.
 */
import { SisterMind } from './nova-mind.mjs';
import { NovaAgentRouter, route, handoff, availability } from './nova-agent-router.mjs';
import {
  createTask, listTasks, checkpoint, resumeTask, completeSubtask,
  escalateSubtask, cancelSubtask, cancelTask, recordFailure, recoverTask,
  taskStateSnapshot, assertVerifiedEvidence, breakDown,
} from './nova-agent-tasks.mjs';
import { NovaWorkloadLock } from './nova-workload-lock.mjs';

function syncPhoneQuietly() {
  // best-effort mirror to the phone's shared brain; never blocks the result
  try { SisterMind.syncToPhone().catch(() => {}); } catch {}
}

export function agentTool(act = {}) {
  const action = String(act.action || 'status').toLowerCase();
  switch (action) {
    case 'status':
      return { ok: true, tiers: availability(), lock: NovaWorkloadLock.status(), tasks: listTasks({ limit: 5 }) };

    case 'route': {
      const r = route({ kind: act.kind, complexity: act.complexity, confidence: act.confidence, forced: act.forced || act.tier });
      return { ...r, lock: r.tier === 'core' ? NovaWorkloadLock.status() : undefined };
    }

    case 'breakdown':
      return breakDown(act.objective || act.text || '', { maxSubtasks: act.maxSubtasks });

    case 'task-create': {
      const gate = assertVerifiedEvidence({ claim: act.objective || '', evidence: act.evidence || '' });
      if (!gate.ok) return gate;
      const r = createTask({ objective: act.objective || act.text || '', source: act.source || 'cli', subtasks: act.subtasks });
      if (r.ok && !r.duplicate) syncPhoneQuietly();
      return r;
    }
    case 'task-list':
      return { ok: true, tasks: listTasks({ limit: act.limit, status: act.status }) };
    case 'task-checkpoint':
      return checkpoint(act.taskId, { note: act.note, state: act.state });
    case 'task-resume':
      return resumeTask(act.taskId, { expectHash: act.expectHash || act.hash || '' });
    case 'task-complete': {
      const gate = assertVerifiedEvidence({ claim: act.result || act.evidence || 'done', evidence: act.evidence });
      if (!gate.ok) return gate;
      const r = completeSubtask(act.taskId, act.subtaskId, { result: act.result, evidence: act.evidence });
      if (r.ok) syncPhoneQuietly();
      return r;
    }
    case 'task-escalate':
      return escalateSubtask(act.taskId, act.subtaskId, { reason: act.reason });
    case 'task-fail':
      return recordFailure(act.taskId, act.subtaskId, { note: act.note });
    case 'task-recover':
      return recoverTask(act.taskId, act.subtaskId);
    case 'task-cancel':
      return act.subtaskId
        ? cancelSubtask(act.taskId, act.subtaskId, { reason: act.reason })
        : cancelTask(act.taskId, { reason: act.reason });
    case 'task-state':
      return taskStateSnapshot(act.taskId);

    case 'handoff': {
      const r = handoff({ taskId: act.taskId, from: act.from || 'agent', to: act.to || 'core', reason: act.reason, state: act.state });
      if (r.ok) syncPhoneQuietly();
      return r;
    }

    case 'lock-status':
      return { ok: true, lock: NovaWorkloadLock.status(), freeMib: NovaWorkloadLock.freeMib() };
    case 'lock-acquire':
      // EXCLUSIVE inference scheduling: atomic O_EXCL claim shared with the
      // Python runners. Only the owner of this call releases it.
      return NovaWorkloadLock.acquire({ what: act.what || 'nova-agent inference', timeoutS: act.timeoutS || 0, needMib: act.needMib });
    case 'lock-release':
      return NovaWorkloadLock.release();

    default:
      return { ok: false, error: `Unsupported agent action: ${action}. Use status, route, breakdown, task-create, task-list, task-checkpoint, task-resume, task-complete, task-escalate, task-fail, task-recover, task-cancel, task-state, handoff, lock-status, lock-acquire, lock-release.` };
  }
}

export const NovaAgentBridge = { agentTool, router: NovaAgentRouter, lock: NovaWorkloadLock };
