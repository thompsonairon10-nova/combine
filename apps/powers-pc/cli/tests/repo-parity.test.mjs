// Regression tests: cross-repository source parity (Phase 3).
// Unit cases build miniature repo layouts in temp dirs; the live case
// runs the real check against the sibling Combine checkout when it
// exists on this machine (skipped elsewhere). No network, no services.
import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, writeFileSync, rmSync, existsSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

// Layout differs per repo (standalone: tests/ + tools/ siblings;
// Combine mirror: cli/tests/ with tools/ at the Combine root) — try
// both so this one file stays byte-identical in both repositories.
let checkParity, defaultRoots;
try { ({ checkParity, defaultRoots } = await import('../tools/repo-parity-check.mjs')); }
catch { ({ checkParity, defaultRoots } = await import('../../../../tools/repo-parity-check.mjs')); }

function miniRoots() {
  const base = mkdtempSync(join(tmpdir(), 'nova-parity-'));
  const powers = join(base, 'powers');
  const combine = join(base, 'combine-cli');
  for (const d of [powers, combine]) {
    mkdirSync(join(d, 'cli'), { recursive: true });
    mkdirSync(join(d, 'tests'), { recursive: true });
  }
  return { base, powers, combine };
}
const put = (root, rel, text) => writeFileSync(join(root, rel), text);

test('parity unit: identical trees pass, diverged and one-sided files fail', () => {
  const { base, powers, combine } = miniRoots();
  try {
    put(powers, 'nova-x.mjs', 'export const x = 1;\n');
    put(combine, 'nova-x.mjs', 'export const x = 1;\n');
    let r = checkParity({ powersRoot: powers, combineCliRoot: combine });
    assert.equal(r.ok, true);
    assert.equal(r.identical, 1);

    put(combine, 'nova-x.mjs', 'export const x = 2;\n');
    r = checkParity({ powersRoot: powers, combineCliRoot: combine });
    assert.equal(r.ok, false);
    assert.deepEqual(r.diverged, ['nova-x.mjs']);

    put(combine, 'nova-x.mjs', 'export const x = 1;\n');
    put(powers, 'nova-only-powers.mjs', 'export const y = 1;\n');
    r = checkParity({ powersRoot: powers, combineCliRoot: combine });
    assert.equal(r.ok, false);
    assert.deepEqual(r.onlyPowers, ['nova-only-powers.mjs']);
  } finally { rmSync(base, { recursive: true, force: true }); }
});

test('parity unit: documented exceptions and bridge-port normalization never fail silently', () => {
  const { base, powers, combine } = miniRoots();
  try {
    // Excluded file may differ freely but is always reported.
    put(powers, 'cli/mac-voice-gemini-live.py', '# standalone voice tweaks\n');
    put(combine, 'cli/mac-voice-gemini-live.py', '# combine voice baseline\n');
    // Combine-only test for the Combine-hosted terminal-sync module.
    put(combine, 'tests/term-sync-model.test.mjs', '// combine-only test\n');
    // Bridge: identical except the documented default-port line.
    put(powers, 'cli/nova-mcp-stdio-bridge.mjs', "const PORT_RAW = process.env.NOVA_MCP_PORT || '17655';\nforward();\n");
    put(combine, 'cli/nova-mcp-stdio-bridge.mjs', "const PORT_RAW = process.env.NOVA_MCP_PORT || '17658'; // combine hosting\nforward();\n");

    const r = checkParity({ powersRoot: powers, combineCliRoot: combine });
    assert.equal(r.ok, true, JSON.stringify(r));
    assert.deepEqual(r.normalized, ['cli/nova-mcp-stdio-bridge.mjs']);
    assert.ok(r.exceptions.some(e => e.file === 'cli/mac-voice-gemini-live.py'));
    assert.ok(r.exceptions.some(e => e.file === 'tests/term-sync-model.test.mjs'));
  } finally { rmSync(base, { recursive: true, force: true }); }
});

test('parity live: Nova-Powers-CLI and Combine cli/ are byte-identical in synced scopes', (t) => {
  const roots = defaultRoots();
  if (!existsSync(roots.powersRoot) || !existsSync(roots.combineCliRoot)) {
    t.skip('sibling Combine checkout not present on this machine');
    return;
  }
  const r = checkParity(roots);
  assert.equal(r.ok, true,
    `diverged=${JSON.stringify(r.diverged)} onlyPowers=${JSON.stringify(r.onlyPowers)} onlyCombine=${JSON.stringify(r.onlyCombine)}`);
  assert.ok(r.identical >= 200, `expected full synced tree, got identical=${r.identical}`);
});

test('parity live: synced capability modules exist on both sides', (t) => {
  const roots = defaultRoots();
  if (!existsSync(roots.powersRoot) || !existsSync(roots.combineCliRoot)) { t.skip('sibling checkout absent'); return; }
  for (const name of ['nova-agent-bridge.mjs', 'nova-agent-router.mjs', 'nova-agent-tasks.mjs',
    'nova-superpowers.mjs', 'nova-workload-lock.mjs', 'power10-standards.mjs',
    'nova-runtime-version.mjs', 'nova-terminal-model.mjs']) {
    assert.ok(existsSync(join(roots.powersRoot, name)), `standalone missing ${name}`);
    assert.ok(existsSync(join(roots.combineCliRoot, name)), `combine missing ${name}`);
  }
  assert.ok(existsSync(join(roots.combineCliRoot, 'superpowers', 'routes.json')), 'combine superpowers data synced');
  assert.ok(existsSync(join(roots.combineCliRoot, 'nova-powers-ui', 'style-h.html')), 'combine style-h.html synced');
});
