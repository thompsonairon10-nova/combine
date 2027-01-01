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


import { createHash } from 'node:crypto';

const hash = value => createHash('sha256').update(value).digest('hex');
const inspect = new Set(['read_file','read_window','grep','search_files','glob','list_dir','diagnose_error','parse_errors']);
const plans = [
  'Inspect the first diagnostic and verify the prerequisite with a read-only probe.',
  'Choose a different authorized tool, such as the source reader instead of a shell command.',
  'Isolate the smallest failing input and compare expected and actual state.',
  'Work on independent checks and recheck the prerequisite before resuming.'
];

export function createRecoveryTracker() {
  return { totalFailures:0, failures:0, walls:0, calls:0, segment:0, stalled:0, pivots:0,
    pivotEvidence:0, rejected:0, plan:0, blocker:'', evidence:new Set(), streaks:new Map(),
    closed:new Set(), history:[], segmentEvidence:0, checkpoint:0, pending:new Set() };
}

function methodFor(act) {
  const cmd = String(act.cmd || act.command || '').trim();
  const command = ['run_command','debug_run','repro','rerun_last'].includes(act.tool);
  const tokens = cmd.replace(/^cd\s+\S+\s*(?:&&|;)\s*/, '').split(/\s+/);
  const verb = tokens[0].split('/').pop();
  const method = command ? ['command',verb,verb === 'git' ? tokens[1] : ''] : [act.tool,act.action || ''];
  return hash(JSON.stringify([method, act.cwd || '', act.path || act.target || act.repo || '']));
}

export function verificationPassed(r = {}) {
  if (!r || r.blocked || r.wall || r.error || isExemptResult(r) || r.ok === false || r.verified === false || r.timedOut ||
      (r.status && !['SUCCESS','PASS','VERIFIED','OK'].includes(String(r.status).toUpperCase())) ||
      (r.verdict && !['PASS','VERIFIED'].includes(r.verdict)) ||
      (r.exitCode !== undefined && r.exitCode !== 0)) return false;
  return r.verified === true || r.verdict === 'PASS' || (r.ok === true && r.exitCode === 0);
}

function evidenceFor(act,r,failed) {
  if (r.beforeHash && r.afterHash && r.beforeHash !== r.afterHash) return hash('state:'+r.afterHash);
  if (failed) return '';
  const verified = verificationPassed(r) && (r.verified === true || r.verdict === 'PASS' ||
    ['verify','debug_run','repro','compile_all','verify_syntax'].includes(act.tool));
  const value = r.sha256 || r.contentHash || r.diff || r.content || r.stdout || r.output || r.text ||
    (verified ? r.summary || 'verified' : '');
  if (!verified && !r.sha256 && !r.contentHash && !r.diff && !inspect.has(act.tool) &&
      !['run_command','debug_run','repro','sandbox_test'].includes(act.tool)) return '';
  if (typeof value !== 'string') return '';
  const text = value.replace(/\b\d{4}-\d\d-\d\d[T ]\d\d:\d\d:\d\d(?:\.\d+)?Z?/g,'<time>')
    .replace(/\b\d{13}\b/g,'<time>').replace(/\s+/g,' ').trim();
  if (!text || /^(ok|done|success)$/i.test(text)) return '';
  return hash((verified ? 'verified:' : 'data:') + text);
}

export function recoveryBlockerText(tool, error) {
  return 'BLOCKED: ' + tool + ' — ' + String(error || 'no new evidence').slice(0,300);
}

function redirect(t,reason) {
  return 'RECOVERY: ' + reason + ' ' + plans[t.plan++ % plans.length] +
    ' Retain the prior diagnostics. Do not repeat the failed route or bypass approval.';
}

export function checkRecoveryAttempt(t, act = {}) {
  if (t.blocker) return {allowed:false,message:t.blocker};
  if (t.closed.has(methodFor(act))) {
    t.rejected++;
    return {allowed:false,message:redirect(t,'This method is closed until fresh evidence arrives.')};
  }
  return {allowed:true};
}

export function noteAttempt(t, act = {}, result = {}) {
  const tool = String(act.tool || 'unknown');
  const signature = actionSignature(act);
  const respond = (action,message='',error='') => ({action,tool,signature,count:t.failures,message,error});
  if (t.blocker) return respond('block',t.blocker);
  if (!result || typeof result !== 'object') result = {ok:false,error:'Missing structured result'};
  if (isExemptResult(result)) {
    t.pending.add(hash(signature));
    return respond('exempt');
  }
  if (result.ok === true || verificationPassed(result)) t.pending.delete(hash(signature));
  const wall = result.wall === true || result.status === 'BLOCKED' || result.blocked === true || /^BLOCKED:/i.test(result.error || '');
  const failed = wall || result.ok === false || result.verified === false || result.timedOut ||
    ['FAILED','TIMEOUT','UNKNOWN'].includes(result.status) || result.verdict === 'FAIL' ||
    (typeof result.exitCode === 'number' && result.exitCode !== 0);
  const key = methodFor(act);
  const proof = evidenceFor(act,result,failed);
  const fresh = proof && !t.evidence.has(proof);
  t.calls++;
  if (failed) {
    if (wall) t.walls++; else t.totalFailures++;
    t.failures++;
    t.history.push({step:t.calls, tool, method:key, wall, exit:result.exitCode ?? null});
    if (t.history.length > 100) t.history.shift();
  }
  if (fresh) {
    t.evidence.add(proof);
    t.stalled = t.rejected = 0;
    t.closed.clear();
    t.streaks.clear();
    if (!failed) t.failures = 0;
  } else t.stalled++;
  if (t.calls % 32 === 0) {
    t.checkpoint = t.calls;
    if (t.evidence.size > t.segmentEvidence) t.segment++;
    t.segmentEvidence = t.evidence.size;
  }
  if (t.totalFailures >= 100) {
    t.blocker = recoveryBlockerText(tool,'100 errors reached. Check the diagnostic history before resuming.');
    return respond('block',t.blocker);
  }
  if (fresh) return respond('progress');
  if (!failed && verificationPassed(result) && ['verify','verify_syntax','compile_all'].includes(tool)) t.failures = 0;
  const error = failed ? describeResultFailure(result) : '';
  if (failed) t.streaks.set(key,(t.streaks.get(key)||0)+1);
  const pivot = wall || (failed && t.streaks.get(key)>=2);
  if (pivot) t.closed.add(key);
  if (t.stalled >= 6 || (pivot && t.pivots >= 3 &&
      (t.pivots >= 6 || t.evidence.size <= t.pivotEvidence))) {
    // Begin another diagnostic pass without clearing closures or replaying actions.
    t.stalled = 0;
    return respond('switch',redirect(t,'No further progress in this pass. Change the diagnostic approach.'),error);
  }
  if (pivot) {
    t.pivots++;
    t.pivotEvidence=t.evidence.size;
    return respond('switch',redirect(t,'The current route is blocked.'),error);
  }
  return respond(failed?'continue':'observed','',error);
}

// End a round window only if it went stale. An explicit owner ceiling wins.
export function continueWindow(t, ownerLimit) {
  if (ownerLimit || t.blocker || t.totalFailures >= 100) return false;
  if (t.segment <= (t.lastWindow || 0) && t.walls <= (t.lastWalls || 0)) return false;
  t.lastWindow = t.segment;
  t.lastWalls = t.walls;
  return true;
}

export function recoveryReceipt(t) {
  return { calls:t.calls, errors:t.totalFailures, walls:t.walls, segments:t.segment,
    checkpoint:t.checkpoint, evidence:t.evidence.size, diagnostics:t.history.slice(-12) };
}

export function canConfirm(t, lastChange, lastCheck, unresolved, plan) {
  return !t.blocker && !t.pending.size && !t.failures && lastCheck > 0 && lastCheck >= lastChange &&
    unresolved === 0 && !(plan?.steps || []).some(step => !step.done);
}
