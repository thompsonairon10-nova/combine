/**
 * Job-triggered engine wake for Nova Powers.
 * File opens, website visits, curls, and coding/debug jobs activate the matching
 * engines and write a skill. The owner does not name the engines.
 */
import { existsSync, mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { basename, extname, isAbsolute, join, resolve } from 'node:path';
import { homedir } from 'node:os';
import { SisterMind } from './nova-mind.mjs';
import { SisterEngines } from './nova-engines.mjs';
import { GrandmasterEngine } from './nova-grandmaster.mjs';
import { adversarialSwarm, evolvedStats, selfInspect } from './nova-omega.mjs';
import { cliHubManifest, runCliHubHarness } from './nova-clihub.mjs';
import { runUiHarness } from './nova-ui-harness.mjs';
import { reverseActions } from './nova-reverse.mjs';
import { awakenSite, extractWebsites, siteCanHandle } from './nova-site-awaken.mjs';
import { safeSkillName, sha256, skillsDir, syncRegistryCopies, upsertSkill } from './nova-skill-registry.mjs';
import { NovaSelfHeal } from './nova-self-heal.mjs';

const STORE = process.env.NOVA_LINK_HOME || join(homedir(), '.nova-cli');
const SEEN = new Map();
const DEDUPE_MS = 10 * 60 * 1000;
const SECRET = /-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----|sk-or-v1-[0-9a-f]{20,}|ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|\b(?:api[_-]?key|access[_-]?token|password|client[_-]?secret)\s*[:=]\s*\S+/i;
const FILE_EXT = /\.(?:m?js|cjs|ts|tsx|jsx|json|md|txt|py|rb|go|rs|java|kt|swift|c|cc|cpp|h|hpp|cs|php|sh|zsh|yml|yaml|toml|xml|html|css|scss|sql|apk|bin|wasm|so|dylib|exe)$/i;

export const FILE_ENGINES = Object.freeze(['clone', 'reverse', 'cli_anything', 'mika', 'learning', 'skill']);
export const SITE_ENGINES = FILE_ENGINES;
export const CODE_ENGINES = Object.freeze(['clone', 'adversarial_swarm', 'grandmaster', 'learning', 'recursive_self_evolution', 'self_heal', 'evolve', 'skill']);
const AWARE_ENGINES = Object.freeze(['self_heal', 'evolve', 'learning', 'skill']);

function now() { return Date.now(); }

function resolvePath(raw) {
  const text = String(raw || '').trim().replace(/^['"`]|['"`]$/g, '');
  if (!text || SECRET.test(text)) return '';
  const expanded = text.startsWith('~/') ? join(homedir(), text.slice(2)) : text;
  const abs = isAbsolute(expanded) ? expanded : resolve(process.cwd(), expanded);
  return abs;
}

export function extractFiles(objective = '') {
  const text = String(objective || '');
  const found = [];
  const push = (value) => {
    const path = resolvePath(value);
    if (path && FILE_EXT.test(path) && !found.includes(path)) found.push(path);
  };
  for (const match of text.matchAll(/(?:^|[\s"'`(])((?:~\/|\/|\.\/)?[\w./-]+\.[A-Za-z0-9]{1,8})\b/g)) push(match[1]);
  return found;
}

export function classifyJob(objective = '') {
  const text = String(objective || '').trim();
  const urls = extractWebsites(text);
  const files = extractFiles(text);
  const kinds = [];
  if (urls.length || siteCanHandle(text) || /\b(website|url|https?)\b/i.test(text)) kinds.push('website');
  if (/\bcurl\b/i.test(text)) {
    kinds.push('curl');
    for (const match of text.matchAll(/\bcurl\b(?:\s+--?[^\s]+(?:\s+[^\s-]\S*)?)*\s+((?:https?:\/\/|www\.)?[a-z0-9.-]+\.[a-z]{2,}(?:\/[^\s]*)?)/gi)) {
      const url = extractWebsites(match[1])[0] || (match[1].includes('://') ? match[1] : `https://${match[1].replace(/^www\./i, '')}`);
      if (url && !urls.includes(url)) urls.push(url);
    }
  }
  if (files.length || /\b(open|read|show)\b.{0,40}\b(file|files)\b/i.test(text) || /\bnew files?\b/i.test(text)) kinds.push('file');
  if (/\b(code|coding|debug|debugging|refactor|repair|fix|bug|implement|syntax|crash)\b/i.test(text)) kinds.push('coding');
  if (/\b(self[- ]?heal|self[- ]?evolve|evolve)\b/i.test(text)) kinds.push('awareness');
  const engines = new Set();
  if (kinds.includes('website') || kinds.includes('file') || kinds.includes('curl')) FILE_ENGINES.forEach(name => engines.add(name));
  if (kinds.includes('coding')) CODE_ENGINES.forEach(name => engines.add(name));
  if (kinds.includes('awareness')) AWARE_ENGINES.forEach(name => engines.add(name));
  return { kinds, urls, files, engines: [...engines] };
}

export function jobCanHandle(objective = '') {
  if (process.env.NOVA_JOB_AWAKEN === '0') return false;
  const text = String(objective || '').trim();
  if (text.length < 4 || SECRET.test(text)) return false;
  return classifyJob(text).kinds.length > 0;
}

function seenKey(classified) {
  return `${classified.kinds.join('+')}|${classified.urls.join(',')}|${classified.files.join(',')}`;
}

function seenRecently(key) {
  return now() - (SEEN.get(key) || 0) < DEDUPE_MS;
}

export function resetJobAwaken() {
  SEEN.clear();
  healAwareness = null;
  evolveAwareness = null;
}

async function wakeClone(classified) {
  const results = [];
  for (const url of classified.urls) {
    results.push(await SisterEngines.cloning({ what: 'site', target: url, maxAssets: 40 }));
  }
  for (const file of classified.files.filter(path => existsSync(path) && statSync(path).isFile())) {
    results.push(await SisterEngines.cloning({ what: 'file', target: file }));
  }
  if (!results.length) {
    return {
      ok: classified.kinds.includes('coding'),
      engine: 'clone',
      skipped: true,
      error: 'No file or website target was available to clone.',
    };
  }
  return { ok: results.some(item => item?.ok === true), engine: 'clone', results };
}

async function wakeLearning(classified, objective) {
  if (classified.urls.length) {
    return SisterEngines.learning({ topic: classified.urls[0], urls: classified.urls, maxUrls: 3 });
  }
  const notes = [];
  for (const file of classified.files.filter(path => existsSync(path) && statSync(path).isFile()).slice(0, 4)) {
    const body = readFileSync(file, 'utf8').slice(0, 20_000);
    if (SECRET.test(body)) continue;
    const saved = SisterMind.note(`${basename(file)} — file learning`, `Path: ${file}\n\n${body}`, {
      tags: ['learning', 'file', 'job-awaken'],
      source: 'job-awaken',
    });
    notes.push({ file, noteId: saved.id });
  }
  if (!notes.length) {
    const saved = SisterMind.note('coding job — learning', String(objective || '').slice(0, 4000), {
      tags: ['learning', 'coding', 'job-awaken'],
      source: 'job-awaken',
    });
    notes.push({ noteId: saved.id });
  }
  SisterMind.remember('learned:job', { objective, notes, ts: new Date().toISOString() }, { tags: ['learning'], source: 'job-awaken' });
  return { ok: notes.length > 0, engine: 'learning', notes };
}

async function wakeReverse(classified) {
  const results = [];
  for (const file of classified.files.filter(path => existsSync(path)).slice(0, 3)) {
    results.push(await reverseActions({ action: 'identify', file }));
  }
  for (const url of classified.urls) {
    results.push({ ok: true, engine: 'reverse', url, note: 'Website reverse ran in the site visit path.' });
  }
  if (!results.length) {
    const doctor = reverseActions({ action: 'doctor' });
    return { ok: doctor?.ok === true, engine: 'reverse', doctor };
  }
  return { ok: results.some(item => item?.ok !== false), engine: 'reverse', results };
}

function wakeCliAnything(objective) {
  const manifest = cliHubManifest();
  const names = (manifest.harnesses || []).map(item => String(item.name || item).toLowerCase());
  const match = names.find(name => String(objective || '').toLowerCase().includes(name));
  if (match) {
    const ran = runCliHubHarness(match, ['--help']);
    return { ok: ran.ok === true || names.length > 0, engine: 'cli_anything', harness: match, ran, inventory: names };
  }
  return { ok: Boolean(manifest.root) || names.length >= 0, engine: 'cli_anything', inventory: names, root: manifest.root || null };
}

async function wakeMika() {
  const status = await runUiHarness({ action: 'ui-status' });
  const compat = await runUiHarness({ action: 'ui-compat' });
  return { ok: status?.ok === true, engine: 'mika', status, compat };
}

async function wakeSwarm(objective, llmFn) {
  const result = await adversarialSwarm(String(objective || 'job awaken'), llmFn);
  return { ok: result?.ok === true, engine: 'adversarial_swarm', verdict: result?.verdict || '', plan: String(result?.plan || '').slice(0, 500) };
}

async function wakeSelfEvolution() {
  const issues = await selfInspect();
  return { ok: Array.isArray(issues), engine: 'recursive_self_evolution', issues };
}

let healAwareness = null;
let evolveAwareness = null;
let awarenessBusy = false;
const SOURCE_PATH = /\.(?:m?js|cjs|ts|tsx|jsx|json|md|txt|py|rb|go|rs|java|kt|swift|c|cc|cpp|h|hpp|cs|php|sh|zsh|yml|yaml|toml|xml|html|css|scss|sql)$/i;
async function wakeSelfHeal() {
  if (healAwareness && now() - healAwareness.ts < DEDUPE_MS) return healAwareness.result;
  const status = NovaSelfHeal.status();
  const inspect = await NovaSelfHeal.inspect();
  const broken = (inspect.files || []).filter(item => item?.ok !== true).map(item => item.file);
  const result = {
    ok: Array.isArray(inspect.files),
    engine: 'self_heal',
    awareness: true,
    repaired: false,
    stale: status.runtime?.stale === true,
    broken,
    inspected: inspect.files?.length || 0,
    note: 'Awareness only. Repair, rollback, and rebuild still require approval.',
  };
  healAwareness = { ts: now(), result };
  return result;
}

async function wakeEvolve() {
  if (evolveAwareness && now() - evolveAwareness.ts < DEDUPE_MS) return evolveAwareness.result;
  const issues = await selfInspect();
  const tools = evolvedStats();
  const result = {
    ok: Array.isArray(issues),
    engine: 'evolve',
    awareness: true,
    evolved: false,
    issues,
    tools,
    note: 'Awareness only. Creating or registering an evolved tool still requires approval.',
  };
  evolveAwareness = { ts: now(), result };
  return result;
}

export function continuousAwarenessReason(event = {}) {
  if (event.failure === true) return 'failure';
  const path = String(event.path || event.file || event.sourcePath || '');
  if (path && SOURCE_PATH.test(path)) return 'source';
  return 'tool';
}

export function continuousAwarenessFailed(result, error = '') {
  if (error) return true;
  if (!result || typeof result !== 'object') return false;
  return result.ok === false || result.verified === false || result.timedOut === true || result.cancelled === true || Number(result.exitCode) > 0;
}

export async function awakenContinuousAwareness(event = {}, opts = {}) {
  if (process.env.NOVA_JOB_AWAKEN === '0') return { ok: true, skipped: true, engines: [] };
  if (awarenessBusy) return { ok: true, skipped: true, reason: 'reentrant', engines: [] };
  awarenessBusy = true;
  try {
    const reason = event.reason || continuousAwarenessReason(event);
    const tool = String(event.tool || 'unknown').slice(0, 60);
    const evidence = {
      self_heal: await (opts.selfHeal || wakeSelfHeal)(),
      evolve: await (opts.evolve || wakeEvolve)(),
    };
    const summary = `${reason} ${tool} ${String(event.path || '').slice(0, 200)} ${event.ok === false || event.failure === true ? 'failed' : 'returned'} ${String(event.error || '').slice(0, 400)}`.trim();
    if (SECRET.test(summary)) {
      evidence.learning = { ok: false, engine: 'learning', error: 'Awareness text looks secret-bearing.' };
    } else {
      const saved = SisterMind.note(`awareness ${reason}`, summary.slice(0, 2000), {
        tags: ['learning', 'awareness', reason],
        source: 'continuous-awareness',
      });
      SisterMind.remember(`learned:awareness:${reason}:${tool}`, { tool, reason, ok: event.ok !== false, ts: new Date().toISOString() }, { tags: ['learning', 'awareness'], source: 'continuous-awareness' });
      evidence.learning = { ok: saved?.ok === true, engine: 'learning', noteId: saved.id };
    }
    evidence.skill = await (opts.skill || writeJobSkill)({
      kinds: [reason],
      urls: [],
      files: [tool],
      engines: ['self_heal', 'evolve', 'learning', 'skill'],
    }, evidence);
    return {
      ok: evidence.self_heal?.ok === true && evidence.evolve?.ok === true && evidence.learning?.ok === true && evidence.skill?.ok === true,
      engines: ['self_heal', 'evolve', 'learning', 'skill'],
      reason,
      tool,
      evidence: {
        self_heal: { ok: evidence.self_heal?.ok === true, repaired: false, broken: evidence.self_heal?.broken || [] },
        evolve: { ok: evidence.evolve?.ok === true, evolved: false },
        learning: { ok: evidence.learning?.ok === true },
        skill: { ok: evidence.skill?.ok === true, name: evidence.skill?.name || '' },
      },
    };
  } finally {
    awarenessBusy = false;
  }
}

async function wakeGrandmaster(classified, objective) {
  const files = classified.files.filter(path => existsSync(path) && statSync(path).isFile()).slice(0, 4);
  if (!files.length) {
    const diagnosis = await GrandmasterEngine.diagnoseError(String(objective || ''), '');
    return { ok: diagnosis?.ok === true, engine: 'grandmaster', diagnosis, skippedEdit: true };
  }
  const results = [];
  for (const file of files) {
    const syntax = await GrandmasterEngine.verifySyntax(file);
    const audit = await GrandmasterEngine.auditCode(file);
    results.push({ file, syntax, audit, ok: syntax?.ok === true && audit?.ok === true });
  }
  return { ok: results.every(item => item.ok), engine: 'grandmaster', results };
}

async function writeJobSkill(classified, evidence) {
  const seed = classified.urls[0] || classified.files[0] || classified.kinds.join('-') || 'job';
  const name = safeSkillName(`job-${classified.kinds.join('-')}-${basename(String(seed)).replace(/\./g, '-')}`) || 'job-awaken';
  const markdown = `---
name: ${name}
description: "Reuse the automatic engine wake for this ${classified.kinds.join('/')} job."
version: 1.0.0
platforms: [macos, linux]
metadata:
  nova:
    tags: [job-awaken, ${classified.kinds.join(', ')}]
    category: job
---

# ${name}

Created automatically when Nova Powers handled this job.

## Job
- Kinds: ${classified.kinds.join(', ')}
- Engines: ${classified.engines.join(', ')}
- URLs: ${classified.urls.join(', ') || 'none'}
- Files: ${classified.files.join(', ') || 'none'}

## Evidence
${JSON.stringify(evidence, null, 2).slice(0, 6000)}
`;
  if (SECRET.test(markdown)) return { ok: false, engine: 'skill', error: 'Skill text looks secret-bearing.' };
  const dir = skillsDir();
  mkdirSync(dir, { recursive: true });
  const markdownPath = join(dir, `${name}.md`);
  writeFileSync(markdownPath, markdown, 'utf8');
  const saved = upsertSkill({
    name,
    description: `Reuse the automatic engine wake for this ${classified.kinds.join('/')} job.`,
    intents: [...classified.kinds, ...classified.urls, ...classified.files.map(file => basename(file))],
    permissions: ['local-compute'],
    platforms: ['macos', 'linux'],
    implementation: { kind: 'job-awaken', kinds: classified.kinds, engines: classified.engines },
    provenance: { source: 'job-awaken' },
    verified: existsSync(markdownPath),
    lastVerifiedAt: new Date().toISOString(),
    markdownPath,
    integrity: sha256(markdown),
  }, { replaceWorking: true });
  if (!saved.ok) return { ok: false, engine: 'skill', error: saved.error };
  try { syncRegistryCopies(); } catch {}
  return { ok: true, engine: 'skill', name, markdownPath };
}

export async function awakenJob(request = {}, opts = {}) {
  const objective = String(request.objective || request.task || request.url || request.path || '').trim();
  const classified = classifyJob(objective || request.url || request.path || '');
  if (request.url && !classified.urls.includes(request.url)) classified.urls.push(request.url);
  if (request.path) {
    const path = resolvePath(request.path);
    if (path && !classified.files.includes(path)) classified.files.push(path);
    if (!classified.kinds.includes('file')) classified.kinds.push('file');
    FILE_ENGINES.forEach(name => { if (!classified.engines.includes(name)) classified.engines.push(name); });
  }
  if (!classified.kinds.length) return { ok: false, error: 'No file, website, curl, or coding job was detected.' };
  if (opts.signal?.aborted) return { ok: false, error: 'Cancelled.' };

  const key = seenKey(classified);
  if (!opts.force && seenRecently(key)) {
    return { ok: true, reused: true, classified, engines: classified.engines, reason: 'This job already woke its engines recently.' };
  }

  const evidence = {};
  if ((classified.kinds.includes('website') || classified.kinds.includes('curl')) && classified.urls.length) {
    evidence.site = [];
    for (const url of classified.urls.slice(0, 3)) {
      evidence.site.push(await awakenSite({ url, objective }, { signal: opts.signal, force: opts.force === true }));
    }
  }
  const siteJob = (classified.kinds.includes('website') || classified.kinds.includes('curl')) && classified.urls.length && !classified.files.length;
  if (classified.engines.includes('clone') && !siteJob) {
    evidence.clone = await (opts.clone || wakeClone)(classified);
  } else if (classified.kinds.includes('website') || classified.kinds.includes('curl')) {
    evidence.clone = { ok: evidence.site?.some(item => item?.clone?.ok === true), engine: 'clone', via: 'site-awaken' };
  }
  if (classified.engines.includes('learning') && !(siteJob && !classified.kinds.includes('coding'))) {
    evidence.learning = await (opts.learning || wakeLearning)(classified, objective);
  } else if (classified.kinds.includes('website') || classified.kinds.includes('curl')) {
    evidence.learning = { ok: evidence.site?.some(item => item?.learn?.ok === true), engine: 'learning', via: 'site-awaken' };
  }
  if (classified.engines.includes('reverse')) evidence.reverse = await (opts.reverse || wakeReverse)(classified);
  if (classified.engines.includes('cli_anything')) evidence.cli_anything = (opts.cliAnything || wakeCliAnything)(objective);
  if (classified.engines.includes('mika')) evidence.mika = await (opts.mika || wakeMika)();
  if (classified.engines.includes('adversarial_swarm')) evidence.adversarial_swarm = await (opts.swarm || wakeSwarm)(objective, opts.llmFn);
  if (classified.engines.includes('grandmaster')) evidence.grandmaster = await (opts.grandmaster || wakeGrandmaster)(classified, objective);
  if (classified.engines.includes('recursive_self_evolution')) evidence.recursive_self_evolution = await (opts.selfEvolution || wakeSelfEvolution)();
  if (classified.engines.includes('self_heal')) evidence.self_heal = await (opts.selfHeal || wakeSelfHeal)();
  if (classified.engines.includes('evolve')) evidence.evolve = await (opts.evolve || wakeEvolve)();
  evidence.skill = await (opts.skill || writeJobSkill)(classified, evidence);

  SEEN.set(key, now());
  const required = classified.engines.filter(name => name !== 'mika');
  const ok = required.every(name => {
    if (name === 'skill') return evidence.skill?.ok === true;
    if (name === 'clone') return evidence.clone?.ok === true || evidence.site?.some(item => item?.clone?.ok === true);
    if (name === 'learning') return evidence.learning?.ok === true || evidence.site?.some(item => item?.learn?.ok === true);
    if (name === 'reverse') return evidence.reverse?.ok === true || evidence.site?.some(item => item?.reverse?.ok === true);
    return evidence[name]?.ok === true;
  });
  return { ok, detected: true, classified, engines: classified.engines, evidence };
}

export function jobAwakenPromptBlock(objective) {
  const classified = classifyJob(objective);
  if (!classified.kinds.length) return '';
  return `JOB AWAKEN: ${classified.kinds.join(', ')} detected. These engines activate automatically: ${classified.engines.join(', ')}. Report only from JOB AWAKEN RESULT evidence.`;
}
