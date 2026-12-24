/**
 * Unified skill registry for NovaPhone, Powers CLI, and Combine.
 * Markdown skills stay in the existing skills folders and shelf.
 * This registry adds identity, versions, schemas, evidence, and search.
 */
import { createHash } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, readdirSync, renameSync, writeFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { dirname, join } from 'node:path';

const SECRET = /-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----|sk-or-v1-[0-9a-f]{20,}|ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|AIza[0-9A-Za-z_-]{30,}|\b(?:api[_-]?key|access[_-]?token|password|client[_-]?secret)\s*[:=]\s*\S+/i;

export function registryPath() {
  return process.env.NOVA_SKILL_REGISTRY || join(process.env.NOVA_LINK_HOME || join(homedir(), '.nova-cli'), 'skill-registry.json');
}

export function skillsDir() {
  return process.env.NOVA_SKILLS_DIR || join(process.env.NOVA_POWERS_ROOT || join(homedir(), 'Nova-Powers-CLI'), 'skills');
}

export function sha256(text) {
  return createHash('sha256').update(String(text ?? ''), 'utf8').digest('hex');
}

export function isSecretLike(text) {
  return SECRET.test(String(text || ''));
}

export function safeSkillName(name) {
  const slug = String(name || '').trim().toLowerCase().replace(/[^a-z0-9_.-]+/g, '-').replace(/^-+|-+$/g, '');
  return /^[a-z0-9][a-z0-9_.-]{0,79}$/.test(slug) ? slug : '';
}

function emptyRegistry() {
  return { version: 1, updatedAt: new Date().toISOString(), skills: {}, history: [] };
}

export function loadRegistry() {
  try {
    const raw = JSON.parse(readFileSync(registryPath(), 'utf8'));
    return { ...emptyRegistry(), ...raw, skills: raw.skills && typeof raw.skills === 'object' ? raw.skills : {}, history: Array.isArray(raw.history) ? raw.history : [] };
  } catch {
    return emptyRegistry();
  }
}

export function saveRegistry(registry) {
  const path = registryPath();
  mkdirSync(dirname(path), { recursive: true });
  const next = { ...registry, version: 1, updatedAt: new Date().toISOString() };
  const tmp = `${path}.tmp`;
  writeFileSync(tmp, JSON.stringify(next, null, 2) + '\n', { mode: 0o600 });
  renameSync(tmp, path);
  return next;
}

const GENERIC = new Set(['the', 'and', 'for', 'with', 'from', 'into', 'that', 'this', 'return', 'original', 'length', 'count', 'text', 'string', 'phrase', 'words', 'word']);

function tokens(text) {
  return String(text || '').toLowerCase().split(/[^a-z0-9]+/).filter(t => t.length >= 3);
}

function distinctive(text) {
  return tokens(text).filter(t => !GENERIC.has(t));
}

export function scoreIntent(query, skill) {
  const q = new Set(tokens(query));
  if (!q.size) return 0;
  const hay = new Set(tokens([skill.name, skill.description, ...(skill.intents || []), skill.implementation?.summary || ''].join(' ')));
  if (!hay.size) return 0;
  let hit = 0;
  for (const t of q) if (hay.has(t)) hit++;
  const nameHit = distinctive(skill.name).some(t => q.has(t)) ? 0.25 : 0;
  const distinctiveQuery = distinctive(query);
  const distinctiveHits = distinctiveQuery.filter(t => hay.has(t)).length;
  const distinctiveScore = distinctiveQuery.length ? distinctiveHits / distinctiveQuery.length : 0;
  return Math.min(1, Math.max(hit / q.size, distinctiveScore) + nameHit);
}

function markdownSkills() {
  const dir = skillsDir();
  const out = [];
  try {
    for (const file of readdirSync(dir, { withFileTypes: true })) {
      if (!file.isFile() || !file.name.endsWith('.md') || file.name === 'INDEX.md') continue;
      const path = join(dir, file.name);
      const text = readFileSync(path, 'utf8');
      const name = file.name.slice(0, -3);
      const description = text.match(/^description:\s*["']?(.+?)["']?\s*$/m)?.[1] || '';
      out.push({ name, description, path, text, hash: sha256(text) });
    }
  } catch {}
  return out;
}

export function discoverCapabilities(query = '') {
  const registry = loadRegistry();
  const registered = Object.values(registry.skills).filter(s => s.active !== false);
  const markdown = markdownSkills();
  const byName = new Map(registered.map(s => [s.name, s]));
  for (const md of markdown) {
    if (!byName.has(md.name)) {
      byName.set(md.name, {
        id: `skill:${md.name}`,
        name: md.name,
        description: md.description,
        version: '0.0.0',
        active: true,
        intents: tokens(`${md.name} ${md.description}`),
        provenance: { source: 'markdown-shelf', path: md.path },
        integrity: md.hash,
        markdownPath: md.path,
      });
    }
  }
  const skills = [...byName.values()];
  const ranked = skills
    .map(skill => ({ skill, score: scoreIntent(query, skill) }))
    .filter(row => !query || row.score > 0)
    .sort((a, b) => b.score - a.score);
  return { ok: true, query, count: skills.length, matches: ranked.slice(0, 8), skills };
}

export function getSkill(name) {
  const slug = safeSkillName(name);
  if (!slug) return null;
  const registry = loadRegistry();
  if (registry.skills[slug]) return registry.skills[slug];
  return discoverCapabilities(slug).skills.find(s => s.name === slug) || null;
}

export function verifyIntegrity(skill) {
  if (!skill) return { ok: false, error: 'Skill missing.' };
  if (skill.implementation?.code) {
    const digest = sha256(skill.implementation.code);
    if (skill.implementation.hash && skill.implementation.hash !== digest) {
      return { ok: false, error: 'Implementation hash mismatch.', expected: skill.implementation.hash, actual: digest };
    }
  }
  if (skill.markdownPath && existsSync(skill.markdownPath)) {
    const digest = sha256(readFileSync(skill.markdownPath, 'utf8'));
    if (skill.integrity && skill.integrity !== digest && skill.implementation?.markdownHash && skill.implementation.markdownHash !== digest) {
      return { ok: false, error: 'Skill markdown hash mismatch.' };
    }
  }
  return { ok: true, hash: skill.implementation?.hash || skill.integrity || null };
}

export function upsertSkill(record, { replaceWorking = false } = {}) {
  const name = safeSkillName(record?.name);
  if (!name) return { ok: false, error: 'Skill name is missing or unsafe.' };
  if (isSecretLike(JSON.stringify(record))) return { ok: false, error: 'Skill record contains secret-like material and was refused.' };
  const registry = loadRegistry();
  const previous = registry.skills[name] || null;
  if (previous?.verified === true && record.verified !== true && !replaceWorking) {
    return { ok: false, error: 'Refusing to replace a verified skill with an unverified implementation.', previousVersion: previous.version };
  }
  const now = new Date().toISOString();
  const next = {
    id: record.id || previous?.id || `skill:${name}`,
    name,
    description: String(record.description || previous?.description || '').slice(0, 400),
    intents: Array.isArray(record.intents) ? record.intents.map(String).slice(0, 24) : (previous?.intents || tokens(name)),
    version: String(record.version || previous?.version || '1.0.0'),
    permissions: Array.isArray(record.permissions) ? record.permissions.map(String) : (previous?.permissions || ['local-compute']),
    platforms: Array.isArray(record.platforms) ? record.platforms.map(String) : (previous?.platforms || ['macos', 'linux', 'android-via-powers']),
    inputSchema: record.inputSchema || previous?.inputSchema || { type: 'object' },
    outputSchema: record.outputSchema || previous?.outputSchema || { type: 'object' },
    dependencies: Array.isArray(record.dependencies) ? record.dependencies : (previous?.dependencies || []),
    implementation: record.implementation || previous?.implementation || null,
    tests: record.tests || previous?.tests || [],
    history: [...(previous?.history || []), ...(record.history || [])].slice(-50),
    limitations: Array.isArray(record.limitations) ? record.limitations : (previous?.limitations || []),
    metrics: record.metrics || previous?.metrics || { runs: 0, passes: 0, failures: 0, lastDurationMs: null },
    recovery: record.recovery || previous?.recovery || 'Re-run isolated validation, then roll back to the last verified snapshot if the check fails.',
    provenance: record.provenance || previous?.provenance || { source: 'skill-factory' },
    lastVerifiedAt: record.lastVerifiedAt || previous?.lastVerifiedAt || null,
    verified: record.verified === true,
    active: record.active !== false,
    markdownPath: record.markdownPath || previous?.markdownPath || join(skillsDir(), `${name}.md`),
    integrity: record.integrity || previous?.integrity || null,
    updatedAt: now,
    createdAt: previous?.createdAt || now,
  };
  if (next.implementation?.code) next.implementation.hash = sha256(next.implementation.code);
  registry.skills[name] = next;
  registry.history.push({ at: now, action: previous ? 'update' : 'register', name, version: next.version, verified: next.verified });
  if (registry.history.length > 500) registry.history.splice(0, registry.history.length - 500);
  saveRegistry(registry);
  return { ok: true, skill: next, previous };
}

export function setSkillActive(name, active) {
  const skill = getSkill(name);
  if (!skill || !loadRegistry().skills[safeSkillName(name)]) return { ok: false, error: `Skill ${name} is not in the registry.` };
  return upsertSkill({ ...skill, active: active === true, verified: skill.verified }, { replaceWorking: true });
}

export function recordExecution(name, event) {
  const registry = loadRegistry();
  const skill = registry.skills[safeSkillName(name)];
  if (!skill) return { ok: false, error: 'Skill is not registered.' };
  const metrics = skill.metrics || { runs: 0, passes: 0, failures: 0, lastDurationMs: null };
  metrics.runs += 1;
  if (event?.ok) metrics.passes += 1; else metrics.failures += 1;
  metrics.lastDurationMs = event?.durationMs ?? metrics.lastDurationMs;
  skill.metrics = metrics;
  skill.history = [...(skill.history || []), { at: new Date().toISOString(), ...event }].slice(-50);
  registry.skills[skill.name] = skill;
  saveRegistry(registry);
  return { ok: true, skill };
}

export function duplicateOf(record) {
  const registry = loadRegistry();
  const intent = String(record?.description || record?.name || '');
  for (const skill of Object.values(registry.skills)) {
    if (skill.name === record.name) return skill;
    const overlap = distinctive(intent).filter(t => distinctive([skill.name, skill.description, ...(skill.intents || [])].join(' ')).includes(t));
    if (overlap.length >= 2 && scoreIntent(intent, skill) >= 0.85 && skill.verified) return skill;
  }
  return null;
}

export function syncRegistryCopies() {
  const src = registryPath();
  if (!existsSync(src)) return { ok: false, error: 'Registry has not been written yet.' };
  const copies = [];
  const combine = process.env.NOVA_COMBINE_CLI_ROOT || join(homedir(), 'combine', 'apps', 'powers-pc', 'cli');
  const targets = [
    join(process.env.NOVA_LINK_HOME || join(homedir(), '.nova-cli'), 'skill-registry.json'),
    join(combine, '.nova-skill-registry.json'),
  ];
  const body = readFileSync(src);
  for (const dest of targets) {
    if (dest === src) continue;
    try {
      mkdirSync(dirname(dest), { recursive: true });
      writeFileSync(dest, body, { mode: 0o600 });
      copies.push(dest);
    } catch (e) {
      copies.push({ dest, error: e.message });
    }
  }
  return { ok: true, copies, hash: sha256(body) };
}
