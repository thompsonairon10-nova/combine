#!/usr/bin/env node
import { createHash } from 'node:crypto';
import {
  copyFileSync, existsSync, mkdirSync, readFileSync, readdirSync,
  renameSync, rmSync, writeFileSync,
} from 'node:fs';
import { dirname, join, relative, resolve, sep } from 'node:path';
import { homedir } from 'node:os';
import { fileURLToPath } from 'node:url';

const COMBINE = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const ROOTS = {
  nova: resolve(process.env.NOVA_REPO || join(homedir(), 'nova')),
  combine: resolve(process.env.COMBINE_REPO || COMBINE),
  powers: resolve(process.env.POWERS_REPO || join(homedir(), 'Nova-Powers-CLI')),
};
const STATE_FILE = process.env.NOVA_REPO_SYNC_STATE || join(homedir(), '.nova-cli', 'repo-sync-state.json');
const MAPS = [
  { group: 'nova', left: 'nova', leftDir: 'project/src/com/nova/agent', right: 'combine', rightDir: 'apps/phone-android/src/com/nova/agent', filter: p => p.endsWith('.kt') && p !== 'NovaGeneratedDocumentCatalog.kt' },
  { group: 'nova', left: 'nova', leftDir: 'tests', right: 'combine', rightDir: 'apps/phone-android/tests', filter: p => p === 'test_phone_terminal_history_contract.py' || p.startsWith('terminal-echo/') },
  { group: 'powers', left: 'powers', leftDir: '.', right: 'combine', rightDir: 'apps/powers-pc/cli', filter: p => !p.includes('/') && /\.(?:mjs|js|py|sh)$/.test(p) },
  { group: 'powers', left: 'powers', leftDir: 'cli', right: 'combine', rightDir: 'apps/powers-pc/cli/cli', filter: p => !p.startsWith('tests/') && /\.(?:mjs|js|py|sh|swift)$/.test(p) },
  { group: 'powers', left: 'powers', leftDir: 'cli/tests', right: 'combine', rightDir: 'apps/powers-pc/cli/tests', filter: p => /\.(?:mjs|js|py|sh)$/.test(p) },
  { group: 'powers', left: 'powers', leftDir: 'terminal-sync', right: 'combine', rightDir: 'apps/powers-pc/terminal-sync', filter: p => /\.(?:mjs|js|py|sh)$/.test(p) },
];
const sha = b => createHash('sha256').update(b).digest('hex');
const idFor = (map, rel) => `${map.group}:${map.leftDir}:${rel}`;
const pathFor = (map, side, rel) => join(ROOTS[side], side === map.left ? map.leftDir : map.rightDir, rel);
const hashAt = path => {
  try { return existsSync(path) ? sha(readFileSync(path)) : null; } catch { return null; }
};
const listFiles = (root, prefix = '') => {
  if (!existsSync(root)) return [];
  const out = [];
  for (const name of readdirSync(root, { withFileTypes: true })) {
    if (name.name === '.git' || name.name === 'node_modules' || name.name === '__pycache__') continue;
    const abs = join(root, name.name);
    const rel = prefix ? `${prefix}/${name.name}` : name.name;
    if (name.isDirectory()) out.push(...listFiles(abs, rel));
    else if (name.isFile()) out.push(rel.split(sep).join('/'));
  }
  return out;
};
function collectPairs() {
  const pairs = new Map();
  for (const map of MAPS) {
    const leftRoot = join(ROOTS[map.left], map.leftDir);
    const rightRoot = join(ROOTS[map.right], map.rightDir);
    const paths = new Set([...listFiles(leftRoot), ...listFiles(rightRoot)].filter(map.filter));
    for (const rel of paths) pairs.set(idFor(map, rel), { map, rel, leftPath: pathFor(map, map.left, rel), rightPath: pathFor(map, map.right, rel) });
  }
  return pairs;
}
function loadState() {
  try { return JSON.parse(readFileSync(STATE_FILE, 'utf8')); }
  catch { return { version: 1, files: {} }; }
}
function saveState(state) {
  mkdirSync(dirname(STATE_FILE), { recursive: true });
  const temp = `${STATE_FILE}.tmp`;
  writeFileSync(temp, JSON.stringify(state, null, 2) + '\n', { mode: 0o600 });
  renameSync(temp, STATE_FILE);
}
function copySide(from, to) {
  if (!existsSync(from)) { rmSync(to, { force: true }); return; }
  mkdirSync(dirname(to), { recursive: true });
  copyFileSync(from, to);
}
function help() {
  console.log(`Repo sync (local files only)\n\nCommands:\n  --init                         Snapshot current copies; no files copied\n  --sync                         Propagate one-sided changes; conflicts stop\n  --resolve GROUP:PATH --from SIDE  Resolve a named conflict (SIDE: nova, powers, or combine)\n\nExamples:\n  node tools/repo-sync.mjs --init\n  node tools/repo-sync.mjs --sync\n  node tools/repo-sync.mjs --resolve nova:project/src/com/nova/agent/NovaMainActivity.kt --from nova\n\nState: ${STATE_FILE}`);
}
const args = process.argv.slice(2);
if (!args.length || args.includes('--help')) { help(); process.exit(0); }
const state = loadState();
const pairs = collectPairs();
const init = args.includes('--init');
const sync = args.includes('--sync');
const resolveArg = args.includes('--resolve') ? args[args.indexOf('--resolve') + 1] : '';
const fromArg = args.includes('--from') ? args[args.indexOf('--from') + 1] : '';
if (init) {
  if (existsSync(STATE_FILE)) {
    console.error(`Baseline already exists at ${STATE_FILE}; refusing to reset it.`);
    process.exit(2);
  }
  let shared = 0, conflicts = 0;
  for (const [id, pair] of pairs) {
    const l = hashAt(pair.leftPath), r = hashAt(pair.rightPath);
    if (l === null && r === null) continue;
    const equal = l === r;
    state.files[id] = { leftHash: l, rightHash: r, mode: equal ? 'shared' : 'manual' };
    if (equal) shared++; else conflicts++;
  }
  state.version = 1;
  saveState(state);
  console.log(`Initialized baseline: ${shared} shared files; ${conflicts} existing differences marked manual. No source files copied.`);
  process.exit(0);
}
if (resolveArg) {
  const pairEntry = [...pairs].find(([id, p]) => id === resolveArg ||
    `${p.map.group}:${p.map.leftDir === '.' ? '' : p.map.leftDir + '/'}${p.rel}` === resolveArg ||
    `${p.map.group}:${p.map.rightDir}/${p.rel}` === resolveArg);
  if (!pairEntry) { console.error(`No mapped file matches ${resolveArg}`); process.exit(2); }
  const [id, pair] = pairEntry;
  if (fromArg !== pair.map.left && fromArg !== pair.map.right) {
    console.error(`Choose --from ${pair.map.left} or --from ${pair.map.right}`); process.exit(2);
  }
  const from = fromArg === pair.map.left ? pair.leftPath : pair.rightPath;
  const to = fromArg === pair.map.left ? pair.rightPath : pair.leftPath;
  copySide(from, to);
  const hash = hashAt(from);
  state.files[id] = { leftHash: hash, rightHash: hash, mode: 'shared' };
  saveState(state);
  console.log(`Resolved and aligned ${resolveArg} from ${fromArg}; now included in sync.`);
  process.exit(0);
}
if (!sync) { help(); process.exit(2); }
if (!existsSync(STATE_FILE)) {
  console.error(`No baseline found. Run --init first; this records current differences without copying files.`);
  process.exit(2);
}
let copied = 0, conflicts = 0, newManual = 0;
for (const [id, pair] of pairs) {
  const l = hashAt(pair.leftPath), r = hashAt(pair.rightPath);
  let base = state.files[id];
  if (!base) {
    if (l === null && r === null) continue;
    if (l === r) {
      state.files[id] = { leftHash: l, rightHash: r, mode: 'shared' };
      continue;
    }
    state.files[id] = { leftHash: l, rightHash: r, mode: 'manual' };
    console.log(`MANUAL (new divergent file): ${id}`);
    newManual++;
    continue;
  }
  if (base.mode !== 'shared') {
    if (l !== base.leftHash || r !== base.rightHash) {
      console.log(`MANUAL (pre-existing divergence changed): ${id}`);
      conflicts++;
    }
    continue;
  }
  const leftChanged = l !== base.leftHash;
  const rightChanged = r !== base.rightHash;
  if (!leftChanged && !rightChanged) continue;
  if (l === r) {
    state.files[id] = { leftHash: l, rightHash: r, mode: 'shared' };
    console.log(`MATCHED: ${id}`);
    continue;
  }
  if (leftChanged && rightChanged) {
    console.log(`CONFLICT (both changed): ${id}`);
    conflicts++;
    continue;
  }
  const from = leftChanged ? pair.leftPath : pair.rightPath;
  const to = leftChanged ? pair.rightPath : pair.leftPath;
  copySide(from, to);
  const hash = hashAt(from);
  state.files[id] = { leftHash: hash, rightHash: hash, mode: 'shared' };
  console.log(`SYNCED ${leftChanged ? pair.map.left : pair.map.right} → ${leftChanged ? pair.map.right : pair.map.left}: ${id}`);
  copied++;
}
saveState(state);
console.log(`Done: ${copied} copied, ${conflicts} conflicts, ${newManual} new divergent files left untouched.`);
