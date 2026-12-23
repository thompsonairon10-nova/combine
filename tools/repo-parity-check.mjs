#!/usr/bin/env node
/**
 * Cross-repository source parity check: Nova-Powers-CLI (canonical)
 * vs Combine apps/powers-pc/cli (mirror). Fails (exit 1) on any
 * diverged or one-sided file inside the synchronized scopes, so the
 * two repos can never silently drift apart again. Run after any edit
 * on either side: `node tools/repo-parity-check.mjs`.
 *
 * Scopes (repo-sync contract, Phase 3):
 *   root *.mjs        powers/*.mjs          <-> combineCli/*.mjs
 *   cli mapped        powers/cli/*          <-> combineCli/cli/*
 *   tests             powers/tests/*        <-> combineCli/tests/*
 *   web UI            powers/nova-powers-ui <-> combineCli/nova-powers-ui
 *   superpowers data  powers/superpowers/** <-> combineCli/superpowers/**
 *
 * Explicit exceptions (each with a reason; never silent):
 * - cli/mac-voice-gemini-live.py EXCLUDED both sides: carries
 *   unrelated local voice-loop edits in the standalone working tree.
 *   Remove this exception once those edits land or are discarded.
 * - tests/term-sync-model.test.mjs COMBINE-ONLY: tests the
 *   Combine-hosted terminal-sync module, which has no standalone
 *   counterpart (standalone runs the stream server instead).
 * - cli/nova-mcp-stdio-bridge.mjs port default NORMALIZED: standalone
 *   defaults to its stream-proxy port (17655), Combine to the direct
 *   MCP daemon port (17658). Both honor NOVA_MCP_PORT; only the
 *   literal default line is normalized before comparison.
 * - apps/powers-pc/terminal-sync/** is outside these scopes entirely
 *   (Combine-hosted; see README-RETIRED-TOP-LEVEL.md history).
 */
import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { join, relative } from 'node:path';
import { homedir } from 'node:os';
import { pathToFileURL } from 'node:url';

export const EXCLUDED = new Map([
  ['cli/mac-voice-gemini-live.py', 'unrelated local voice-loop edits in standalone working tree'],
]);
export const COMBINE_ONLY = new Map([
  ['tests/term-sync-model.test.mjs', 'tests Combine-hosted terminal-sync (no standalone counterpart)'],
]);
const NORMALIZATIONS = [
  [/const PORT_RAW = process\.env\.NOVA_MCP_PORT \|\| '\d+';[^\n]*/g, "const PORT_RAW = process.env.NOVA_MCP_PORT || '<PORT>';"],
];

function normalize(rel, text) {
  let out = text;
  if (rel === 'cli/nova-mcp-stdio-bridge.mjs') {
    for (const [re, rep] of NORMALIZATIONS) out = out.replace(re, rep);
  }
  return out;
}

function hashText(text) {
  return createHash('sha256').update(text, 'utf8').digest('hex');
}

function listFiles(root, predicate) {
  const out = new Map();
  if (!existsSync(root)) return out;
  const walk = (dir) => {
    for (const e of readdirSync(dir, { withFileTypes: true })) {
      if (e.name === 'node_modules' || e.name === '.git' || e.name === '__pycache__') continue;
      const full = join(dir, e.name);
      if (e.isDirectory()) walk(full);
      else if (e.isFile()) {
        const rel = relative(root, full).split('\\').join('/');
        if (predicate(rel)) out.set(rel, full);
      }
    }
  };
  walk(root);
  return out;
}

const SCOPES = [
  { name: 'root', left: '', right: '', file: r => /^[^/]+\.mjs$/.test(r) },
  { name: 'cli', left: 'cli', right: 'cli', file: r => /\.(mjs|js|py|sh|swift)$/.test(r) },
  { name: 'tests', left: 'tests', right: 'tests', file: r => /\.(mjs|py|sh)$/.test(r) },
  { name: 'ui', left: 'nova-powers-ui', right: 'nova-powers-ui', file: () => true },
  { name: 'superpowers', left: 'superpowers', right: 'superpowers', file: () => true },
];

export function defaultRoots() {
  const home = homedir();
  return {
    powersRoot: process.env.NOVA_POWERS_ROOT || join(home, 'Nova-Powers-CLI'),
    combineCliRoot: process.env.NOVA_COMBINE_CLI_ROOT || join(home, 'combine', 'apps', 'powers-pc', 'cli'),
  };
}

/**
 * Compare every synchronized scope. Pure file reading; no writes.
 * Returns { ok, identical, diverged, onlyPowers, onlyCombine,
 *           exceptions: [{file, reason}], normalized: [...] }.
 */
export function checkParity({ powersRoot, combineCliRoot } = defaultRoots()) {
  const result = { ok: true, identical: 0, diverged: [], onlyPowers: [], onlyCombine: [], exceptions: [], normalized: [] };
  for (const scope of SCOPES) {
    const leftFiles = listFiles(join(powersRoot, scope.left), scope.file);
    const rightFiles = listFiles(join(combineCliRoot, scope.right), scope.file);
    const keys = new Set([...leftFiles.keys(), ...rightFiles.keys()]);
    for (const relKey of [...keys].sort()) {
      const globalRel = scope.left ? `${scope.left}/${relKey}` : relKey;
      if (EXCLUDED.has(globalRel)) {
        result.exceptions.push({ file: globalRel, reason: EXCLUDED.get(globalRel) });
        continue;
      }
      if (COMBINE_ONLY.has(globalRel) && !leftFiles.has(relKey) && rightFiles.has(relKey)) {
        result.exceptions.push({ file: globalRel, reason: COMBINE_ONLY.get(globalRel) });
        continue;
      }
      const l = leftFiles.get(relKey), r = rightFiles.get(relKey);
      if (!l) { result.onlyCombine.push(globalRel); continue; }
      if (!r) { result.onlyPowers.push(globalRel); continue; }
      const lt = normalize(globalRel, readFileSync(l, 'utf8'));
      const rt = normalize(globalRel, readFileSync(r, 'utf8'));
      if (hashText(lt) === hashText(rt)) {
        result.identical++;
        if (readFileSync(l, 'utf8') !== readFileSync(r, 'utf8')) result.normalized.push(globalRel);
      } else {
        result.diverged.push(globalRel);
      }
    }
  }
  result.ok = result.diverged.length === 0 && result.onlyPowers.length === 0 && result.onlyCombine.length === 0;
  return result;
}

const isMain = process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href;
if (isMain) {
  const args = process.argv.slice(2);
  const opt = (name) => { const i = args.indexOf(name); return i >= 0 ? args[i + 1] : null; };
  const roots = defaultRoots();
  if (opt('--powers')) roots.powersRoot = opt('--powers');
  if (opt('--combine-cli')) roots.combineCliRoot = opt('--combine-cli');
  if (!existsSync(roots.powersRoot) || !existsSync(roots.combineCliRoot)) {
    console.error(`parity roots missing: powers=${roots.powersRoot} combineCli=${roots.combineCliRoot}`);
    process.exit(2);
  }
  const r = checkParity(roots);
  console.log(`repo parity: ${r.identical} identical, ${r.diverged.length} diverged, ${r.onlyPowers.length} powers-only, ${r.onlyCombine.length} combine-only, ${r.exceptions.length} documented exceptions, ${r.normalized.length} normalized`);
  for (const d of r.diverged) console.log(`  DIVERGED ${d}`);
  for (const d of r.onlyPowers) console.log(`  ONLY-POWERS ${d}`);
  for (const d of r.onlyCombine) console.log(`  ONLY-COMBINE ${d}`);
  for (const e of r.exceptions) console.log(`  EXCEPTION ${e.file} — ${e.reason}`);
  for (const n of r.normalized) console.log(`  NORMALIZED-OK ${n}`);
  if (!r.ok) { console.error('PARITY FAILED — synchronize before committing (see tools/repo-parity-check.mjs header).'); process.exit(1); }
  console.log('PARITY OK');
}
