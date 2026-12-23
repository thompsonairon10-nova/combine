/**
 * Two-failure recovery tracker (RECOVERY.md, enforced in the controller).
 * Progress = new verified evidence. Changing arguments or repeating a
 * command is not progress. Security refusals/approval holds/STOP are
 * exempt and are never counted as failures to work around.
 */

const VOLATILE_KEYS = new Set(['approved', 'confirm', 'timeout', 'signal', '_job']);

function stableValue(value, depth = 0) {
  if (depth > 4) return undefined;
  if (typeof value === 'string') return value.trim().replace(/\s+/g, ' ').slice(0, 500);
  if (typeof value === 'number' || typeof value === 'boolean' || value === null) return value;
  if (Array.isArray(value)) return value.slice(0, 20).map(v => stableValue(v, depth + 1));
  if (value && typeof value === 'object') {
    const out = {};
    for (const k of Object.keys(value).sort()) {
      if (VOLATILE_KEYS.has(k)) continue;
      const v = stableValue(value[k], depth + 1);
      if (v !== undefined) out[k] = v;
    }
    return out;
  }
  return undefined;
}

export function actionSignature(act = {}) {
  const pick = {};
  for (const k of ['tool', 'action', 'subcmd', 'cmd', 'command', 'cwd', 'path', 'dir', 'root', 'pattern', 'query', 'url', 'name', 'repo', 'app', 'pkg', 'selector', 'task', 'text', 'args', 'argv', 'steps', 'browser', 'model', 'level']) {
    if (act[k] !== undefined) pick[k] = act[k];
  }
  return `${String(act.tool || 'unknown')}|${JSON.stringify(stableValue(pick) || {})}`;
}

export function isExemptResult(result = {}) {
  if (!result || typeof result !== 'object') return false;
  if (result.needsApproval === true || result.approvalCard || result.upgradeCard) return true;
  // Structured execution state: a still-RUNNING command (duplicate suppressed) or a
  // cancelled one is not a genuine failure — never count it toward the switch/block budget.
  const status = String(result.status || '');
  if (status === 'RUNNING' || result.running === true || result.duplicate === true) return true;
  if (status === 'CANCELLED' || result.cancelled === true) return true;
  const err = String(result.error || '');
  return /(?:approval|held for your approval|owner approval|signing keys|confirmation prompt|protected|STOP|user cancelled|job cancelled)/i.test(err);
}

/** Human-readable failure description built from STRUCTURED state — never raw
 *  stdout/TAP body. Uses status, exit code, timeout/cancel flags and the
 *  command's own error line; falls back to a bounded summary. */
export function describeResultFailure(result = {}) {
  if (!result || typeof result !== 'object') return String(result || 'failed').slice(0, 300);
  const status = typeof result.status === 'string' ? result.status : '';
  const parts = [];
  if (status) parts.push(status);
  if (typeof result.exitCode === 'number' && Number.isFinite(result.exitCode)) parts.push(`exit ${result.exitCode}`);
  if (result.timedOut === true && status !== 'TIMEOUT') parts.push('timed out');
  const clean = (s) => String(s || '').replace(/\s+/g, ' ').trim();
  const err = typeof result.error === 'string' ? clean(result.error) : '';
  const summary = typeof result.summary === 'string' ? clean(result.summary) : '';
  if (err) parts.push(err);
  else if (summary) parts.push(summary);
  else if (result.ok === false) parts.push('failed');
  let text = parts.join(' · ');
  if (result.logPath) text += ` [log: ${result.logPath}]`;
  return text.slice(0, 300);
}


/** A tracker belongs to one controller turn. Successful operations alone
 * do not establish progress. Only explicit verification clears failures. */
export function createRecoveryTracker() {
  return { totalFailures: 0, failures: 0, method: '', alternate: '', blocker: '', rejected: 0 };
}

function methodFor(act = {}) {
  const tool = String(act.tool || 'unknown');
  if (tool === 'verify') return 'verification';
  if (['run_command', 'debug_run', 'repro', 'rerun_last'].includes(tool)) return 'command';
  if (['read_file', 'read_window', 'grep', 'search_files', 'glob', 'list_dir'].includes(tool)) return 'inspection:' + tool;
  if (tool === 'sandbox_test') return 'sandbox';
  if (tool === 'self_heal' && act.action === 'preview') return 'sandbox';
  return tool;
}

export function recoveryBlockerText(tool, error) {
  return `I couldn’t complete the task after several attempts. The last attempt using ${tool} failed: ${String(error || 'failed').slice(0, 300)}. The current task state is preserved for review.`;
}

/** Check before executing. A cosmetic command or argument change does not
 * authorize retrying the method that reached the failure limit. */
export function checkRecoveryAttempt(tracker, act = {}) {
  const method = methodFor(act);
  if (tracker.blocker) return { allowed: false, message: tracker.blocker };
  // Verification must remain available after a method switch.
  if (act.tool === 'verify' && (tracker.method !== 'verification' || tracker.alternate)) return { allowed: true };
  if (method.startsWith('inspection:') || method === 'sandbox') return { allowed: true };
  let message = '';
  if (tracker.failures >= 2 && method === tracker.method) {
    message = 'Inspect the original error and select a different available method. A temporary sandbox test is available for JavaScript.';
  }
  if (message) {
    tracker.rejected++;
    if (tracker.rejected >= 6) tracker.blocker = 'The recovery attempts reached their limit. Review the recorded error and available methods before continuing.';
    return { allowed: false, message: tracker.blocker || message };
  }
  return { allowed: true };
}

export function noteAttempt(tracker, act = {}, result = {}) {
  const tool = String(act.tool || result.tool || 'unknown');
  const signature = actionSignature(act);
  const method = methodFor(act);
  if (isExemptResult(result)) return { action: 'exempt', tool, signature, count: tracker.failures };
  if (result?.ok !== false && (result?.verified === true || result?.verdict === 'PASS')) {
    tracker.failures = 0;
    tracker.method = '';
    tracker.alternate = '';
    tracker.blocker = '';
    tracker.rejected = 0;
    return { action: 'progress', tool, signature, count: 0 };
  }
  if (result?.ok !== false) return { action: 'observed', tool, signature, count: tracker.failures };
  // Explain the failure from structured execution state (status/exit/error/log),
  // never by quoting raw stdout (a TAP body or "ok 9" line is not an error).
  const error = describeResultFailure(result);
  tracker.totalFailures++;
  if (!tracker.method) tracker.method = method;
  if (tracker.failures >= 2 && !tracker.alternate && method !== tracker.method) tracker.alternate = method;
  tracker.failures++;
  if (tracker.failures >= 4 && tracker.alternate) {
    tracker.blocker = recoveryBlockerText(tool, error);
    return { action: 'block', tool, signature, count: tracker.failures, error, message: tracker.blocker };
  }
  if ([2, 4, 6].includes(tracker.failures)) {
    return { action: 'switch', tool, signature, count: tracker.failures, error,
      message: `RECOVERY: Two attempts made no verified progress (${error}). Inspect the evidence and switch to a different method. Verify the result. Changing arguments alone does not reset the counter.` };
  }
  return { action: 'continue', tool, signature, count: tracker.failures, error };
}
