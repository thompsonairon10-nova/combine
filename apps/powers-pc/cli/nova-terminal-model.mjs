import { mkdirSync, readFileSync, writeFileSync, renameSync } from 'node:fs';
import { join } from 'node:path';
import { randomUUID } from 'node:crypto';

const filename = 'terminal-model-selection.json';

export function validateTerminalModel(provider, model) {
  if (!['openrouter', 'local', 'experiential'].includes(provider)) return null;
  const id = String(model || '').trim();
  if (id && !/^[a-zA-Z0-9][a-zA-Z0-9._:/@+-]{0,199}$/.test(id)) return null;
  if (provider === 'openrouter' && !id) return null;
  return { provider, model: id };
}

export function readTerminalModelSelection(store) {
  try {
    const data = JSON.parse(readFileSync(join(store, filename), 'utf8'));
    const selection = validateTerminalModel(data.provider, data.model);
    return selection && typeof data.revision === 'string' ? { ...selection, revision: data.revision } : null;
  } catch { return null; }
}

export function writeTerminalModelSelection(store, provider, model) {
  const selection = validateTerminalModel(provider, model);
  if (!selection) throw new Error('Invalid model selection.');
  mkdirSync(store, { recursive: true, mode: 0o700 });
  const revision = randomUUID();
  const temp = join(store, filename + '.' + revision + '.tmp');
  writeFileSync(temp, JSON.stringify({ ...selection, revision }) + '\n', { mode: 0o600, flag: 'wx' });
  renameSync(temp, join(store, filename));
  return { ...selection, revision };
}

export function isPlanStepPlaceholder(text) {
  return typeof text === 'string' && /^Step \d+ \(details unavailable\)$/.test(text.trim());
}

const PLAN_STEP_FIELDS = ['text', 'title', 'label', 'step', 'name', 'summary', 'description', 'task', 'action', 'progress', 'detail', 'target'];

function readablePlanValue(v) {
  return typeof v === 'string' && v.trim() && v.trim() !== '[object Object]' ? v.trim() : null;
}

function planStepDeepText(v, depth = 0) {
  const direct = readablePlanValue(v);
  if (direct) return direct;
  if (depth >= 3 || v == null) return null;
  if (Array.isArray(v)) {
    for (const item of v) {
      const t = planStepDeepText(item, depth + 1);
      if (t) return t;
    }
    return null;
  }
  if (typeof v !== 'object') return null;
  for (const k of PLAN_STEP_FIELDS) {
    const t = planStepDeepText(v[k], depth + 1);
    if (t) return t;
  }
  const fromDetails = planStepDeepText(v.details, depth + 1);
  if (fromDetails) return fromDetails;
  return readablePlanValue(v.details?.path) || readablePlanValue(v.details?.project);
}

export function planStepText(step, index = 0) {
  return planStepDeepText(step) || 'Step ' + (index + 1) + ' (details unavailable)';
}

// Recognize explicit model switches sent from a Powers terminal tab.
// Ordinary commands and model-list requests remain local to the CLI.
export function parseSharedModelCommand(line) {
  const input = String(line || '').trim();
  if (/^\/local$/i.test(input)) return validateTerminalModel('local', '');
  const match = input.match(/^\/(?:openrouter|or|cloud)\s+([^\s]+)$/i);
  if (!match) return null;
  const model = /^(auto|easy|recommended|default|free|pick)$/i.test(match[1]) ? 'openrouter/free' : match[1];
  return validateTerminalModel('openrouter', model);
}

// Apply only an explicit, validated model command from the phone Powers
// terminal. The caller decides which Powers session receives the command.
export function applySharedModelCommand(store, line) {
  const selection = parseSharedModelCommand(line);
  return selection
    ? writeTerminalModelSelection(store, selection.provider, selection.model)
    : null;
}
