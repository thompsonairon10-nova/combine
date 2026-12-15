/**
 * Auto-learn loop (vision item 4).
 * After 2 no-progress attempts on the same signature, the recovery
 * tracker returns action:'switch'. This module turns that switch into
 * ONE evidence-backed research step: derive a learn topic from the
 * failing tool + error, emit the exact auto_learn call shape, and
 * rate-limit it so we never research in a loop.
 * Pure + testable. No network here — the caller runs auto_learn once.
 */
import { actionSignature } from './nova-recovery.mjs';

export function topicFromFailure(act = {}, error = '') {
  const tool = String(act.tool || 'unknown');
  const err = String(error || '').slice(0, 200);
  const base = tool.replace(/^nova[_-]?powers[_-]?/i, '').replace(/_/g, ' ') || 'task';
  return `${base} failure: ${err || 'no progress after 2 attempts'}`.slice(0, 240);
}

export function shouldAutoLearn(noteResult = {}, tracker = {}) {
  if (!noteResult || noteResult.action !== 'switch') return { trigger: false };
  const last = tracker.lastAutoLearnAt || 0;
  const cooldownMs = 10 * 60 * 1000;
  if (Date.now() - last < cooldownMs) return { trigger: false, reason: 'cooldown' };
  return { trigger: true, topic: topicFromFailure(noteResult, noteResult.error) };
}

export function buildAutoLearnCall(act = {}, error = '') {
  const topic = topicFromFailure(act, error);
  return {
    tool: 'auto_learn',
    topic,
    instruction: `RECOVERY switch: ${String(act.tool || 'tool')} failed twice with: ${String(error || '').slice(0, 200)}. Research ONE public workaround for this exact failure, save it as a verified skill, then retry with the new method. Do not repeat the old approach.`,
  };
}

export function noteAutoLearnFired(tracker) {
  tracker.lastAutoLearnAt = Date.now();
  tracker.autoLearnCount = (tracker.autoLearnCount || 0) + 1;
  return tracker;
}

// Tiny self-test (node nova-autolearn.mjs)
if (import.meta.url === `file://${process.argv[1]}`) {
  const t = { lastAutoLearnAt: 0 };
  const sw = { action: 'switch', tool: 'browser', error: 'timeout on login page' };
  const a = shouldAutoLearn(sw, t);
  console.log('shouldAutoLearn:', a.trigger, a.topic);
  console.log('call:', JSON.stringify(buildAutoLearnCall({ tool: 'browser' }, sw.error)));
  console.log('cooldown blocks:', shouldAutoLearn(sw, { lastAutoLearnAt: Date.now() }).trigger === false);
  console.log('non-switch no trigger:', shouldAutoLearn({ action: 'continue' }, t).trigger === false);
}
