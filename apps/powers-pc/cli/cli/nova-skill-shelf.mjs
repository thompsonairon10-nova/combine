// Offline-first shelf for reusable skills and explicitly shared durable facts.
// Chat transcripts, credentials, and unmarked runtime memory never sync.
import { createHash } from 'node:crypto';
import { copyFileSync, existsSync, mkdirSync, readFileSync, readdirSync, renameSync, writeFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { dirname, join, resolve, sep } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const localRoot = resolve(HERE, '..');
const combineCandidate = resolve(HERE, '../../../..');
const runningInCombine = existsSync(join(combineCandidate, 'apps/powers-pc/cli/nova-powers.mjs'));
const POWERS = resolve(process.env.POWERS_REPO || (runningInCombine ? join(homedir(), 'Nova-Powers-CLI') : localRoot));
const COMBINE = resolve(process.env.COMBINE_REPO || (runningInCombine ? combineCandidate : join(POWERS, '..', 'combine')));
const STORE = resolve(process.env.NOVA_LINK_HOME || join(homedir(), '.nova-cli'));
const STATE = resolve(process.env.NOVA_SKILL_SHELF_STATE || join(STORE, 'skill-shelf-state.json'));
const FACTS = resolve(process.env.NOVA_SKILL_SHELF_FACTS || join(STORE, 'memory/facts.json'));
const HANDOFF = resolve(process.env.NOVA_SKILL_SHELF_HANDOFF || join(STORE, 'skill-shelf-memory.json'));
const HISTORY_DIR = resolve(process.env.NOVA_SKILL_SHELF_HISTORY || join(STORE, 'skill-shelf-revisions'));
const ROOTS = { powers: join(POWERS, 'skills'), combine: join(COMBINE, 'apps/powers-pc/cli/skills') };
const sha = data => createHash('sha256').update(data).digest('hex');
const hashAt = path => existsSync(path) ? sha(readFileSync(path)) : null;
const safe = name => /^[a-z0-9][a-z0-9_.-]{0,79}$/.test(String(name || '')) ? String(name) : '';
const isSecret = text => /-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----|sk-or-v1-[0-9a-f]{20,}|ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|AIza[0-9A-Za-z_-]{30,}|\b(?:api[_-]?key|access[_-]?token|password|client[_-]?secret)\s*[:=]\s*\S+/i.test(String(text || ''));
const skillPath = (side, name) => join(ROOTS[side], `${name}.md`);
function load() { try { const x = JSON.parse(readFileSync(STATE, 'utf8')); return { version: 2, skills: {}, history: [], ...x }; } catch { return { version: 2, skills: {}, history: [] }; } }
function save(data) { mkdirSync(dirname(STATE), { recursive: true }); const tmp = `${STATE}.tmp`; writeFileSync(tmp, JSON.stringify(data, null, 2) + '\n', { mode: 0o600 }); renameSync(tmp, STATE); }
function names(side) { try { return readdirSync(ROOTS[side]).filter(f => f.endsWith('.md')).map(f => f.slice(0, -3)).filter(safe).sort(); } catch { return []; } }
function snapshot(name, action, side, file) {
  if (!existsSync(file)) return null;
  const content = readFileSync(file, 'utf8'), digest = sha(content), at = new Date().toISOString();
  const revision = `${Date.now()}-${digest.slice(0, 10)}`;
  const dir = join(HISTORY_DIR, name); mkdirSync(dir, { recursive: true });
  const path = join(dir, `${revision}.md`); writeFileSync(path, content, { mode: 0o600 });
  return { at, revision, name, action, from: side, hash: digest, snapshot: path };
}
function addHistory(state, event) { if (!event) return; state.history.push(event); if (state.history.length > 500) state.history.splice(0, state.history.length - 500); }
function checkSkill(text, name) {
  const issues = [];
  const front = text.match(/^---\s*\n([\s\S]*?)\n---/);
  if (!front) issues.push('Add YAML frontmatter with name and description.');
  else {
    const declaredName = front[1].match(/^name:\s*["']?([^\s"']+)["']?\s*$/m)?.[1];
    if (declaredName !== name) issues.push(`Frontmatter name should be ${name}.`);
    if (!/^description:\s*\S/m.test(front[1])) issues.push('Add a short description.');
  }
  if (text.trim().length < 180) issues.push('Add more useful detail (at least 180 characters).');
  if (!/^#{1,3}\s+.+/m.test(text)) issues.push('Organize the skill with at least one heading.');
  const procedures = (text.match(/^\s*(?:\d+[.)]|[-*])\s+\S/gm) || []).length;
  if (procedures < 2) issues.push('Add at least two actionable steps or checklist items.');
  if (!/(?:verification|verify|validation|check|test|confirm)/i.test(text)) issues.push('Explain how to verify the result.');
  return { ok: issues.length === 0, issues, bytes: Buffer.byteLength(text), steps: procedures };
}
function list() {
  const all = [...new Set([...names('powers'), ...names('combine')])];
  const rows = all.map(n => { const p = hashAt(skillPath('powers', n)), c = hashAt(skillPath('combine', n)); return `${n}: ${p && c ? (p === c ? 'matched' : 'CONFLICT') : p ? 'Powers only' : 'Combine only'}`; });
  const counts = { matched: 0, conflicts: 0, powersOnly: 0, combineOnly: 0 };
  for (const line of rows) { if (line.endsWith('matched')) counts.matched++; else if (line.endsWith('CONFLICT')) counts.conflicts++; else if (line.endsWith('Powers only')) counts.powersOnly++; else counts.combineOnly++; }
  return { ok: true, action: 'status', count: all.length, counts, skills: rows, output: `Skills ${all.length} · matched ${counts.matched} · conflicts ${counts.conflicts} · Powers only ${counts.powersOnly} · Combine only ${counts.combineOnly}${rows.length ? `\n${rows.join('\n')}` : '\nNo skills found.'}` };
}

function syncSkills(state) {
  let copied = 0, conflicts = 0, added = 0, rejected = 0;
  for (const n of [...new Set([...names('powers'), ...names('combine')])]) {
    const b = state.skills[n], p = hashAt(skillPath('powers', n)), c = hashAt(skillPath('combine', n));
    if (!b) { if (p && p === c) state.skills[n] = { powersHash: p, combineHash: c, mode: 'shared' }; else { state.skills[n] = { powersHash: p, combineHash: c, mode: 'manual' }; added++; } continue; }
    if (b.mode !== 'shared') { if (p !== b.powersHash || c !== b.combineHash) conflicts++; continue; }
    const pc = p !== b.powersHash, cc = c !== b.combineHash;
    if (!pc && !cc) continue;
    if (p === c) { state.skills[n] = { powersHash: p, combineHash: c, mode: 'shared' }; continue; }
    if ((pc && cc) || p === null || c === null) { conflicts++; continue; }
    const from = pc ? 'powers' : 'combine', to = pc ? 'combine' : 'powers', src = skillPath(from, n);
    if (isSecret(readFileSync(src, 'utf8'))) { conflicts++; rejected++; continue; }
    const quality = checkSkill(readFileSync(src, 'utf8'), n);
    if (!quality.ok) { conflicts++; rejected++; continue; }
    const old = snapshot(n, 'before-sync', to, skillPath(to, n));
    mkdirSync(ROOTS[to], { recursive: true }); copyFileSync(src, skillPath(to, n));
    const h = hashAt(src); state.skills[n] = { powersHash: h, combineHash: h, mode: 'shared' };
    addHistory(state, old); addHistory(state, { at: new Date().toISOString(), name: n, action: 'sync', from, hash: h }); copied++;
  }
  return { copied, conflicts, newManual: added, rejected };
}

function memoryAction(action, rawArg = '') {
  const key = String(rawArg || '').trim();
  let facts = {};
  try { facts = JSON.parse(readFileSync(FACTS, 'utf8')); } catch {}
  if (!facts || typeof facts !== 'object' || Array.isArray(facts)) facts = {};
  if (action === 'share' || action === 'unshare') {
    if (!key || !facts[key]) return { ok: false, error: `No remembered fact named ${key || '(empty)'}.` };
    const tags = Array.isArray(facts[key].tags) ? facts[key].tags : [];
    facts[key].tags = action === 'share' ? [...new Set([...tags, 'skill-shelf-share'])] : tags.filter(t => t !== 'skill-shelf-share');
    writeFileSync(FACTS, JSON.stringify(facts, null, 2) + '\n', { mode: 0o600 });
    return { ok: true, output: `${action === 'share' ? 'Marked' : 'Unmarked'} durable fact for handoff: ${key}.` };
  }
  if (action === 'export') {
    const safeFacts = Object.entries(facts).filter(([, v]) => Array.isArray(v?.tags) && v.tags.includes('skill-shelf-share'))
      .filter(([k, v]) => !isSecret(k) && !isSecret(typeof v?.value === 'string' ? v.value : JSON.stringify(v?.value)))
      .map(([key, v]) => ({ key, value: v.value, tags: (v.tags || []).filter(t => t !== 'skill-shelf-share'), ts: v.ts || '' }));
    mkdirSync(dirname(HANDOFF), { recursive: true });
    writeFileSync(HANDOFF, JSON.stringify({ version: 1, exportedAt: new Date().toISOString(), facts: safeFacts }, null, 2) + '\n', { mode: 0o600 });
    return { ok: true, count: safeFacts.length, path: HANDOFF, output: `Exported ${safeFacts.length} explicitly shareable fact(s) to ${HANDOFF}. Copy this file to the other machine's shelf handoff path to transfer.` };
  }
  if (action === 'import') {
    let payload;
    try { payload = JSON.parse(readFileSync(HANDOFF, 'utf8')); } catch { return { ok: false, error: `Handoff file not found or invalid: ${HANDOFF}` }; }
    if (payload?.version !== 1 || !Array.isArray(payload.facts)) return { ok: false, error: 'Unsupported or malformed memory handoff.' };
    let imported = 0, conflicts = 0, rejected = 0;
    for (const item of payload.facts) {
      const k = String(item?.key || '');
      if (!k || isSecret(k) || isSecret(typeof item.value === 'string' ? item.value : JSON.stringify(item.value))) { rejected++; continue; }
      const value = facts[k];
      if (value && JSON.stringify(value.value) !== JSON.stringify(item.value)) { conflicts++; continue; }
      if (!value) { facts[k] = { value: item.value, tags: [...new Set([...(item.tags || []), 'skill-shelf-share'])], source: 'shelf-handoff', ts: item.ts || new Date().toISOString() }; imported++; }
    }
    if (imported) { mkdirSync(dirname(FACTS), { recursive: true }); writeFileSync(FACTS, JSON.stringify(facts, null, 2) + '\n', { mode: 0o600 }); }
    return { ok: true, imported, conflicts, rejected, output: `Imported ${imported} durable fact(s); ${conflicts} existing values preserved; ${rejected} secret-like entries rejected.` };
  }
  return { ok: false, error: 'Memory actions: share <fact-key>, unshare <fact-key>, export, import.' };
}

export function skillShelf(args = []) {
  const [action = 'list', rawName = '', fromArg = ''] = args;
  const name = safe(rawName), state = load();
  if (action === 'list' || action === 'status') return list();
  if (action === 'memory') return memoryAction(rawName || 'help', args.slice(2).join(' '));
  if (action === 'show') {
    if (!name) return { ok: false, error: 'Usage: skill-shelf show <name>' };
    const p = skillPath('powers', name), c = skillPath('combine', name), path = existsSync(p) ? p : c;
    if (!existsSync(path)) return { ok: false, error: `Skill not found: ${name}` };
    return { ok: true, name, content: readFileSync(path, 'utf8') };
  }
  if (action === 'check') {
    if (!name) return { ok: false, error: 'Usage: skill-shelf check <name>' };
    const p = skillPath('powers', name), c = skillPath('combine', name), path = existsSync(p) ? p : c;
    if (!existsSync(path)) return { ok: false, error: `Skill not found: ${name}` };
    const result = checkSkill(readFileSync(path, 'utf8'), name);
    return { ok: true, name, quality: result, output: `${name}: ${result.ok ? 'quality checks passed' : `${result.issues.length} improvement(s) suggested`} · ${result.bytes} bytes · ${result.steps} steps${result.issues.length ? `\n- ${result.issues.join('\n- ')}` : ''}` };
  }
  if (action === 'history') {
    const rows = state.history.filter(x => !name || x.name === name).slice(-50);
    return { ok: true, history: rows, output: rows.map(x => `${x.at} ${x.action} ${x.name} from ${x.from || '—'} (${x.revision || x.hash?.slice(0, 12) || 'no snapshot'})`).join('\n') || 'No history yet.' };
  }
  if (action === 'restore') {
    const revision = String(rawName || '');
    const event = state.history.find(x => x.revision === revision && x.snapshot);
    if (!event) return { ok: false, error: `Revision snapshot not found: ${revision}` };
    const snapPath = resolve(event.snapshot), base = resolve(HISTORY_DIR) + sep;
    if (!snapPath.startsWith(base) || !existsSync(snapPath)) return { ok: false, error: 'Revision snapshot path is invalid or missing.' };
    const content = readFileSync(snapPath, 'utf8');
    if (isSecret(content)) return { ok: false, error: 'Snapshot contains a secret-like value; restore refused.' };
    for (const side of ['powers', 'combine']) {
      const dst = skillPath(side, event.name); addHistory(state, snapshot(event.name, 'before-restore', side, dst));
      mkdirSync(ROOTS[side], { recursive: true }); writeFileSync(dst, content, 'utf8');
    }
    const h = sha(content); state.skills[event.name] = { powersHash: h, combineHash: h, mode: 'shared' };
    addHistory(state, { at: new Date().toISOString(), name: event.name, action: 'restore', from: event.from, hash: h, restoredRevision: revision }); save(state);
    return { ok: true, output: `Restored ${event.name} revision ${revision} to both repos.` };
  }
  if (action === 'init') {
    if (existsSync(STATE)) return { ok: false, error: `Baseline already exists: ${STATE}` };
    const all = [...new Set([...names('powers'), ...names('combine')])];
    for (const n of all) { const p = hashAt(skillPath('powers', n)), c = hashAt(skillPath('combine', n)); state.skills[n] = { powersHash: p, combineHash: c, mode: p && p === c ? 'shared' : 'manual' }; }
    save(state);
    return { ok: true, action, skills: all.length, conflicts: Object.values(state.skills).filter(x => x.mode === 'manual').length, output: `Baseline recorded for ${all.length} skills; existing differences marked manual. No files copied.` };
  }
  if (action === 'sync') {
    if (!existsSync(STATE)) {
      const all = [...new Set([...names('powers'), ...names('combine')])];
      for (const n of all) { const p = hashAt(skillPath('powers', n)), c = hashAt(skillPath('combine', n)); state.skills[n] = { powersHash: p, combineHash: c, mode: p && p === c ? 'shared' : 'manual' }; }
      save(state);
      return { ok: true, initialized: true, skills: all.length, output: `Baseline created for ${all.length} skills; existing differences marked manual. No files copied. Future safe edits sync when used.` };
    }
    const result = syncSkills(state); save(state);
    return { ok: true, ...result, output: `Synced ${result.copied}; ${result.conflicts} conflicts left untouched; ${result.newManual} new divergent skills marked manual; ${result.rejected} failed quality/secret checks.` };
  }
  if (action === 'publish' || action === 'pull') {
    if (!name) return { ok: false, error: `Usage: skill-shelf ${action} <name> [--force]` };
    const from = action === 'publish' ? 'powers' : 'combine', to = action === 'publish' ? 'combine' : 'powers';
    const src = skillPath(from, name), dst = skillPath(to, name);
    if (!existsSync(src)) return { ok: false, error: `${from} skill not found: ${name}` };
    const content = readFileSync(src, 'utf8'), quality = checkSkill(content, name);
    if (isSecret(content)) return { ok: false, error: 'Skill contains a secret-like value; refused to copy it.' };
    if (!quality.ok && fromArg === '--strict') return { ok: false, error: `Quality check failed: ${quality.issues.join(' ')}` };
    if (fromArg !== '--force' && fromArg !== '--strict' && existsSync(dst) && hashAt(src) !== hashAt(dst)) return { ok: false, error: `Refusing to overwrite different ${to} skill. Review it, then pass --force to choose ${from}.` };
    const old = snapshot(name, `before-${action}`, to, dst);
    mkdirSync(ROOTS[to], { recursive: true }); copyFileSync(src, dst);
    const h = hashAt(src); state.skills[name] = { powersHash: h, combineHash: h, mode: 'shared' };
    addHistory(state, old); addHistory(state, { at: new Date().toISOString(), name, action, from, hash: h }); save(state);
    return { ok: true, name, action, quality, output: `${action === 'publish' ? 'Powers → Combine' : 'Combine → Powers'}: ${name}; ${quality.ok ? 'quality checks passed' : `quality suggestions: ${quality.issues.join('; ')}`}; history recorded.` };
  }
  return { ok: false, error: 'Actions: list, show, check <name>, history [name], restore <revision-id>, init, sync, publish <name>, pull <name>, memory share|unshare|export|import.' };
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
  const r = skillShelf(process.argv.slice(2));
  console.log(r.output || r.content || JSON.stringify(r, null, 2));
  if (!r.ok) process.exitCode = 1;
}
