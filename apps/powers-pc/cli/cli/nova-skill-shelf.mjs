// Offline-first, repo-local skill shelf. Sync copies only Markdown skills and
// refuses divergent edits. Runtime memory and credentials never enter this shelf.
import { createHash } from 'node:crypto';
import { copyFileSync, existsSync, mkdirSync, readFileSync, readdirSync, renameSync, writeFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const localRoot = resolve(HERE, '..');
const POWERS = resolve(process.env.POWERS_REPO || (existsSync(join(localRoot, 'nova-powers.mjs')) ? localRoot : join(homedir(), 'Nova-Powers-CLI')));
const combineCandidate = resolve(HERE, '../../../..');
const COMBINE = resolve(process.env.COMBINE_REPO || (existsSync(join(combineCandidate, 'apps/powers-pc/cli/nova-powers.mjs')) ? combineCandidate : join(POWERS, '..', 'combine')));
const STATE = resolve(process.env.NOVA_SKILL_SHELF_STATE || join(homedir(), '.nova-cli', 'skill-shelf-state.json'));
const ROOTS = { powers: join(POWERS, 'skills'), combine: join(COMBINE, 'apps/powers-pc/cli/skills') };
const sha = path => existsSync(path) ? createHash('sha256').update(readFileSync(path)).digest('hex') : null;
const safe = name => /^[a-z0-9][a-z0-9_.-]{0,79}$/.test(String(name || '')) ? String(name) : '';
const containsSecret = path => {
  if (!existsSync(path)) return false;
  const body = readFileSync(path, 'utf8');
  return /-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----|sk-or-v1-[0-9a-f]{20,}|ghp_[A-Za-z0-9]{20,}|AIza[0-9A-Za-z_-]{30,}/i.test(body);
};
const skillPath = (side, name) => join(ROOTS[side], `${name}.md`);
function load() { try { return JSON.parse(readFileSync(STATE, 'utf8')); } catch { return { version: 1, skills: {}, history: [] }; } }
function save(data) { mkdirSync(dirname(STATE), { recursive: true }); const tmp = `${STATE}.tmp`; writeFileSync(tmp, JSON.stringify(data, null, 2) + '\n', { mode: 0o600 }); renameSync(tmp, STATE); }
function names(side) { try { return readdirSync(ROOTS[side]).filter(f => f.endsWith('.md')).map(f => f.slice(0, -3)).filter(safe).sort(); } catch { return []; } }
function record(state, name, action, from, hash) { state.history.push({ at: new Date().toISOString(), name, action, from, hash }); if (state.history.length > 500) state.history.splice(0, state.history.length - 500); }

export function skillShelf(args = []) {
  const [action = 'list', rawName = '', fromArg = ''] = args;
  const name = safe(rawName);
  const state = load();
  if (action === 'list' || action === 'status') {
    const all = [...new Set([...names('powers'), ...names('combine')])];
    const rows = all.map(n => { const p = sha(skillPath('powers', n)), c = sha(skillPath('combine', n)); return `${n}: ${p && c ? (p === c ? 'matched' : 'CONFLICT') : p ? 'Powers only' : 'Combine only'}`; });
    return { ok: true, action, count: all.length, skills: rows, output: rows.length ? rows.join('\n') : 'No skills found.' };
  }
  if (action === 'show') {
    if (!name) return { ok: false, error: 'Usage: skill-shelf show <name>' };
    const p = skillPath('powers', name), c = skillPath('combine', name);
    const path = existsSync(p) ? p : c;
    if (!existsSync(path)) return { ok: false, error: `Skill not found: ${name}` };
    return { ok: true, name, content: readFileSync(path, 'utf8') };
  }
  if (action === 'history') {
    const rows = state.history.filter(x => !name || x.name === name).slice(-50);
    return { ok: true, history: rows, output: rows.map(x => `${x.at} ${x.action} ${x.name} from ${x.from} (${x.hash.slice(0, 12)})`).join('\n') || 'No history yet.' };
  }
  if (action === 'init') {
    if (existsSync(STATE)) return { ok: false, error: `Baseline already exists: ${STATE}` };
    const all = [...new Set([...names('powers'), ...names('combine')])];
    for (const n of all) {
      const p = sha(skillPath('powers', n)), c = sha(skillPath('combine', n));
      state.skills[n] = { powersHash: p, combineHash: c, mode: p && p === c ? 'shared' : 'manual' };
    }
    save(state);
    return { ok: true, action, skills: all.length, conflicts: Object.values(state.skills).filter(x => x.mode === 'manual').length, output: `Baseline recorded for ${all.length} skills; existing differences marked manual. No files copied.` };
  }
  if (action === 'sync') {
    if (!existsSync(STATE)) return { ok: false, error: 'No baseline. Run skill-shelf init first.' };
    let copied = 0, conflicts = 0, added = 0;
    for (const n of [...new Set([...names('powers'), ...names('combine')])]) {
      let b = state.skills[n]; const p = sha(skillPath('powers', n)), c = sha(skillPath('combine', n));
      if (!b) { if (p && p === c) state.skills[n] = { powersHash: p, combineHash: c, mode: 'shared' }; else { state.skills[n] = { powersHash: p, combineHash: c, mode: 'manual' }; added++; } continue; }
      if (b.mode !== 'shared') { if (p !== b.powersHash || c !== b.combineHash) conflicts++; continue; }
      const pc = p !== b.powersHash, cc = c !== b.combineHash;
      if (!pc && !cc) continue;
      if (p === c) { state.skills[n] = { powersHash: p, combineHash: c, mode: 'shared' }; continue; }
      if (pc && cc) { conflicts++; continue; }
      const from = pc ? 'powers' : 'combine', to = pc ? 'combine' : 'powers';
      if (p === null || c === null) { conflicts++; continue; }
      if (containsSecret(skillPath(from, n))) { conflicts++; console.log(`SECRET PATTERN (not synced): ${n}`); continue; }
      mkdirSync(ROOTS[to], { recursive: true }); copyFileSync(skillPath(from, n), skillPath(to, n));
      const h = sha(skillPath(from, n)); state.skills[n] = { powersHash: h, combineHash: h, mode: 'shared' };
      record(state, n, 'sync', from, h); copied++;
    }
    save(state);
    return { ok: true, copied, conflicts, newManual: added, output: `Synced ${copied}; ${conflicts} conflicts left untouched; ${added} new divergent skills marked manual.` };
  }
  if (action === 'publish' || action === 'pull') {
    if (!name) return { ok: false, error: `Usage: skill-shelf ${action} <name>` };
    const from = action === 'publish' ? 'powers' : 'combine', to = action === 'publish' ? 'combine' : 'powers';
    const src = skillPath(from, name), dst = skillPath(to, name);
    if (!existsSync(src)) return { ok: false, error: `${from} skill not found: ${name}` };
    if (containsSecret(src)) return { ok: false, error: 'Skill contains a secret-like value; refused to copy it.' };
    if (fromArg !== '--force' && existsSync(dst) && sha(src) !== sha(dst)) return { ok: false, error: `Refusing to overwrite different ${to} skill. Review it, then pass --force to choose ${from}.` };
    mkdirSync(ROOTS[to], { recursive: true }); copyFileSync(src, dst);
    const h = sha(src); state.skills[name] = { powersHash: h, combineHash: h, mode: 'shared' }; record(state, name, action, from, h); save(state);
    return { ok: true, name, action, output: `${action === 'publish' ? 'Powers → Combine' : 'Combine → Powers'}: ${name} (history recorded).` };
  }
  return { ok: false, error: 'Actions: list, show <name>, history [name], init, sync, publish <name> [--force], pull <name> [--force].' };
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
  const r = skillShelf(process.argv.slice(2));
  console.log(r.output || r.content || JSON.stringify(r, null, 2));
  if (!r.ok) process.exitCode = 1;
}
