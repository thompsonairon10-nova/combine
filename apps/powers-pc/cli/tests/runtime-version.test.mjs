// Regression tests: automatic runtime version awareness.
// Covers: loaded-vs-disk freshness (stale runtime), head movement,
// interrupted updates (partial/missing files), already-fixed repair
// lookup, duplicate implementations, restart safety, post-restart
// verification, checkpoint recovery, other-process staleness, and
// controller/Self-Heal/capabilities/doctor wiring. Isolated temp HOME
// and temp git repos; no network, no services, no production restart.
import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync, writeFileSync, readFileSync, utimesSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, dirname } from 'node:path';
import { spawn, spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const HOME = mkdtempSync(join(tmpdir(), 'nova-runtime-version-'));
process.env.HOME = HOME;
process.env.USERPROFILE = HOME;
process.env.NOVA_LINK_HOME = join(HOME, '.nova-cli');

const REPO = dirname(dirname(fileURLToPath(import.meta.url)));
const {
  WATCHED_MODULES, captureRuntimeIdentity, assessFreshness, findRepairRevision,
  findDuplicateImplementations, assessRestartSafety, verifyRestartOutcome,
  inspectRunningProcesses, describeRuntimeFreshness,
} = await import('../nova-runtime-version.mjs');

function git(cwd, args) {
  const r = spawnSync('git', args, { cwd, encoding: 'utf8', timeout: 20000 });
  assert.equal(r.status, 0, `git ${args.join(' ')} failed: ${r.stderr || r.stdout}`);
  return String(r.stdout || '').trim();
}

function makeRepo() {
  const dir = mkdtempSync(join(tmpdir(), 'nova-rt-repo-'));
  for (const name of WATCHED_MODULES) writeFileSync(join(dir, name), `// ${name} v1\nexport const v = 1;\n`);
  git(dir, ['init', '-q']);
  git(dir, ['config', 'user.email', 'test@example.invalid']);
  git(dir, ['config', 'user.name', 'Runtime Test']);
  git(dir, ['add', '-A']);
  git(dir, ['commit', '-qm', 'initial runtime']);
  return dir;
}

test('freshness: a just-loaded runtime is current; a disk edit makes it provably stale', () => {
  const dir = makeRepo();
  try {
    const identity = captureRuntimeIdentity({ rootDir: dir });
    const before = assessFreshness(identity);
    assert.equal(before.stale, false);
    assert.equal(before.verdict, 'current');
    assert.deepEqual(before.changedFiles, []);

    writeFileSync(join(dir, 'nova-tools.mjs'), '// v2\nexport const v = 2;\n');
    const after = assessFreshness(identity);
    assert.equal(after.stale, true);
    assert.equal(after.verdict, 'stale-runtime');
    assert.deepEqual(after.changedFiles, ['nova-tools.mjs']);
    assert.match(describeRuntimeFreshness(after), /STALE runtime/);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test('freshness: version mismatch — git HEAD moved since load', () => {
  const dir = makeRepo();
  try {
    const identity = captureRuntimeIdentity({ rootDir: dir });
    writeFileSync(join(dir, 'nova-work.mjs'), '// v2\nexport const v = 2;\n');
    git(dir, ['add', '-A']);
    git(dir, ['commit', '-qm', 'second revision']);
    const f = assessFreshness(identity);
    assert.equal(f.stale, true);
    assert.equal(f.headMoved, true);
    assert.notEqual(f.loadedHead, f.diskHead);
    assert.ok(f.loadedHeadShort && f.diskHeadShort && f.loadedHeadShort !== f.diskHeadShort);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test('freshness: interrupted update — partial write is stale, deletion is missing, never a crash', () => {
  const dir = makeRepo();
  try {
    const identity = captureRuntimeIdentity({ rootDir: dir });
    // Interrupted write: file truncated mid-content.
    writeFileSync(join(dir, 'nova-powers.mjs'), '// partial write, cut off');
    let f = assessFreshness(identity);
    assert.equal(f.stale, true);
    assert.deepEqual(f.changedFiles, ['nova-powers.mjs']);

    rmSync(join(dir, 'nova-engines.mjs'));
    f = assessFreshness(identity);
    assert.equal(f.stale, true);
    assert.deepEqual(f.missingFiles, ['nova-engines.mjs']);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test('repair lookup: a defect fixed after the loaded revision is found, not re-repaired', () => {
  const dir = makeRepo();
  try {
    const identity = captureRuntimeIdentity({ rootDir: dir });
    writeFileSync(join(dir, 'nova-recovery.mjs'), '// fixed\nexport const v = 2;\n');
    git(dir, ['add', '-A']);
    git(dir, ['commit', '-qm', 'fix run_command classification edges']);

    const hit = findRepairRevision({ loadedHead: identity.gitHead, keywords: ['run_command'], rootDir: dir });
    assert.equal(hit.alreadyFixedLikely, true);
    assert.ok(hit.commits.length >= 1);
    assert.match(hit.reason, /restart\/re-check/);

    const miss = findRepairRevision({ loadedHead: identity.gitHead, keywords: ['nonexistent-topic-xyz'], rootDir: dir });
    assert.equal(miss.alreadyFixedLikely, false);

    const current = findRepairRevision({ loadedHead: hit.diskHead, rootDir: dir });
    assert.equal(current.alreadyFixedLikely, false);
    assert.match(current.reason, /current revision/);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test('duplicates: identical copies, diverged copies, and absent modules are distinguished', () => {
  const a = mkdtempSync(join(tmpdir(), 'nova-rt-a-'));
  const b = mkdtempSync(join(tmpdir(), 'nova-rt-b-'));
  try {
    for (const name of ['nova-powers.mjs', 'nova-tools.mjs']) {
      writeFileSync(join(a, name), `// ${name}\n`);
      writeFileSync(join(b, name), `// ${name}\n`);
    }
    const roots = [{ label: 'a', dir: a }, { label: 'b', dir: b }];
    let report = findDuplicateImplementations(roots, ['nova-powers.mjs', 'nova-missing.mjs']);
    assert.equal(report.modules['nova-powers.mjs'].verdict, 'identical');
    assert.equal(report.modules['nova-missing.mjs'].verdict, 'absent-everywhere');

    writeFileSync(join(b, 'nova-powers.mjs'), '// diverged\n');
    rmSync(join(b, 'nova-tools.mjs'));
    report = findDuplicateImplementations(roots, ['nova-powers.mjs', 'nova-tools.mjs']);
    assert.equal(report.modules['nova-powers.mjs'].verdict, 'diverged');
    // Only copy A remains: present copies trivially agree, but the
    // missing location is the real finding (sync gap).
    assert.equal(report.modules['nova-tools.mjs'].verdict, 'identical');
    const toolsB = report.modules['nova-tools.mjs'].locations.find(l => l.label === 'b');
    assert.equal(toolsB.exists, false);
    const toolsA = report.modules['nova-tools.mjs'].locations.find(l => l.label === 'a');
    assert.equal(toolsA.exists, true);
  } finally {
    rmSync(a, { recursive: true, force: true });
    rmSync(b, { recursive: true, force: true });
  }
});

test('restart safety: busy, background, saved and pending work each block silent replacement', () => {
  assert.deepEqual(assessRestartSafety({}).safe, true);
  assert.equal(assessRestartSafety({ busy: true }).safe, false);
  assert.match(assessRestartSafety({ busy: true }).reasons[0], /foreground turn/);
  const saved = assessRestartSafety({ savedJobs: 2 });
  assert.equal(saved.safe, false);
  assert.equal(saved.requiresCheckpoint, true);
  assert.equal(assessRestartSafety({ backgroundRunning: ['bg-1'] }).safe, false);
  assert.equal(assessRestartSafety({ pendingApprovals: 1 }).safe, false);
});

test('post-restart verification: current revision + live backends pass; stale/down/mismatch fail honestly', () => {
  const dir = makeRepo();
  try {
    const identity = captureRuntimeIdentity({ rootDir: dir });
    const freshness = assessFreshness(identity);
    const ok = verifyRestartOutcome({
      identity, freshness, expectedHead: identity.gitHead,
      services: [{ name: 'mcp', up: true }, { name: 'stream', up: true }],
      recoveredCheckpoints: 0,
    });
    assert.equal(ok.ok, true);
    assert.equal(ok.verdict, 'restart-verified');
    assert.equal(ok.loadedCurrent, true);
    assert.match(ok.checkpointRecovery.note, /no checkpointed jobs/);

    writeFileSync(join(dir, 'nova-work.mjs'), '// changed after restart check\n');
    const stale = verifyRestartOutcome({ identity, freshness: assessFreshness(identity), services: [] });
    assert.equal(stale.ok, false);
    assert.ok(stale.problems.some(p => /stale/i.test(p)));

    const down = verifyRestartOutcome({
      identity, freshness, services: [{ name: 'mcp', up: false }],
    });
    assert.equal(down.ok, false);
    assert.ok(down.problems.some(p => /not answering: mcp/.test(p)));

    const mismatch = verifyRestartOutcome({ identity, freshness, expectedHead: 'f'.repeat(40) });
    assert.equal(mismatch.ok, false);
    assert.ok(mismatch.problems.some(p => /does not match expected/.test(p)));
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test('checkpoint recovery: saved background work survives and is recoverable after replacement', async () => {
  const { saveBackground, listBackground, canAutoRecover } = await import('../nova-background-checkpoint.mjs');
  const dir = mkdtempSync(join(tmpdir(), 'nova-rt-checkpoints-'));
  try {
    saveBackground({
      id: 'bg-runtime1', status: 'running', task: 'inspect the thing',
      ownerPid: process.pid, localOnly: true, readOnly: true, recoveryAttempts: 0,
    }, dir);
    const saved = listBackground(dir);
    assert.equal(saved.length, 1);
    assert.equal(saved[0].id, 'bg-runtime1');

    // Owner process gone -> auto-recover allowed for local read-only work.
    assert.equal(canAutoRecover(saved[0], () => false), true);
    // Owner still alive -> never double-run the same checkpoint.
    assert.equal(canAutoRecover(saved[0], () => true), false);

    const outcome = verifyRestartOutcome({ recoveredCheckpoints: saved.filter(j => j.status === 'running').length });
    assert.match(outcome.checkpointRecovery.note, /1 checkpointed job\(s\) recovered/);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test('other processes: a process started before a watched module changed is flagged staleLikely', async () => {
  const dir = mkdtempSync(join(tmpdir(), 'nova-rt-proc-'));
  let child = null;
  try {
    writeFileSync(join(dir, 'nova-powers.mjs'), 'setInterval(() => {}, 1000);\n');
    writeFileSync(join(dir, 'nova-tools.mjs'), 'export const v = 1;\n');
    child = spawn(process.execPath, [join(dir, 'nova-powers.mjs')], { stdio: 'ignore' });
    await new Promise(r => setTimeout(r, 600));
    // ps lstart has 1-second granularity: pin mtimes safely in the past
    // so the first verdict is deterministic, then move one into the future.
    const past = new Date(Date.now() - 60000);
    utimesSync(join(dir, 'nova-powers.mjs'), past, past);
    utimesSync(join(dir, 'nova-tools.mjs'), past, past);

    let report = inspectRunningProcesses();
    assert.equal(report.ok, true);
    let mine = report.processes.find(p => p.pid === child.pid);
    assert.ok(mine, 'spawned nova-powers.mjs process must be discovered');
    assert.equal(mine.self, false);
    assert.equal(mine.staleLikely, false);

    const future = new Date(Date.now() + 10000);
    utimesSync(join(dir, 'nova-tools.mjs'), future, future);
    report = inspectRunningProcesses();
    mine = report.processes.find(p => p.pid === child.pid);
    assert.equal(mine.staleLikely, true);
    assert.deepEqual(mine.changedSinceStart, ['nova-tools.mjs']);
  } finally {
    if (child) { try { child.kill('SIGTERM'); } catch {} }
    rmSync(dir, { recursive: true, force: true });
  }
});

test('self-heal integration: status and runtime report the loaded revision', async () => {
  const { NovaSelfHeal } = await import('../nova-self-heal.mjs');
  const status = NovaSelfHeal.status();
  assert.equal(status.ok, true);
  assert.ok(status.runtime, 'status must carry runtime freshness');
  assert.ok(['current', 'stale-runtime'].includes(status.runtime.verdict));

  const runtime = NovaSelfHeal.runtime();
  assert.equal(runtime.pid, process.pid);
  assert.ok(runtime.identity.gitHead, 'loaded git revision must be identified');
  assert.equal(runtime.freshness.loadedHead, runtime.identity.gitHead);
});

test('capability registry carries the runtime revision', async () => {
  const { buildCapabilityRegistry } = await import('../nova-capabilities.mjs');
  const registry = await buildCapabilityRegistry();
  assert.equal(registry.runtime.pid, process.pid);
  assert.ok('stale' in registry.runtime);
  assert.ok(['current', 'stale-runtime'].includes(registry.runtime.verdict));
});

test('doctor reports loaded-vs-disk runtime freshness', async () => {
  const { SisterTools } = await import('../nova-tools.mjs');
  const res = await SisterTools.doctor(REPO);
  assert.equal(res.ok, true);
  assert.equal(res.runtime.pid, process.pid);
  assert.ok('stale' in res.runtime);
  assert.match(res.runtime.description, /runtime/);
});

test('controller wiring: runtime_version tool answers freshness, processes, duplicates, safety', () => {
  const src = `
    const { executeAction } = await import('./nova-powers.mjs');
    const freshness = await executeAction({ tool: 'runtime_version', action: 'freshness' }, null, true);
    const safety = await executeAction({ tool: 'runtime_version', action: 'restart_safety' }, null, true);
    const heal = await executeAction({ tool: 'self_heal', action: 'runtime' }, null, true);
    console.log(JSON.stringify({
      freshnessOk: freshness.ok === true,
      verdict: freshness.freshness?.verdict || null,
      safetyOk: safety.ok === true,
      safetySafe: safety.safety?.safe ?? null,
      healOk: heal.ok === true,
      healPidIsSelf: heal.pid === process.pid,
    }));
    process.exit(0);
  `;
  const r = spawnSync(process.execPath, ['--input-type=module', '-e', src], {
    cwd: REPO, encoding: 'utf8', timeout: 120000,
    env: { ...process.env, HOME, USERPROFILE: HOME, NOVA_LINK_HOME: process.env.NOVA_LINK_HOME },
  });
  assert.equal(r.status, 0, `controller subprocess failed: ${r.stderr || r.stdout}`);
  const line = String(r.stdout || '').trim().split('\n').filter(Boolean).pop();
  const out = JSON.parse(line);
  assert.equal(out.freshnessOk, true);
  assert.ok(['current', 'stale-runtime'].includes(out.verdict));
  assert.equal(out.safetyOk, true);
  assert.equal(typeof out.safetySafe, 'boolean');
  assert.equal(out.healOk, true);
  assert.equal(out.healPidIsSelf, true);
});

test('regression: run_command repairs are preserved in the watched set (recovery/work modules)', () => {
  // The modules whose structured-state repairs landed in 33f04fb/41f3a91
  // must stay watched, or freshness would silently stop covering them.
  for (const name of ['nova-powers.mjs', 'nova-tools.mjs', 'nova-recovery.mjs', 'nova-context-manager.mjs', 'nova-work.mjs']) {
    assert.ok(WATCHED_MODULES.includes(name), `${name} must remain runtime-watched`);
    const text = readFileSync(join(REPO, name), 'utf8');
    assert.ok(text.length > 0, `${name} readable`);
  }
  const tools = readFileSync(join(REPO, 'nova-tools.mjs'), 'utf8');
  assert.match(tools, /RUN_COMMAND_STATUS/, 'structured run_command state still present');
  assert.match(tools, /output exceeded the/, 'honest buffer-limit error still present');
});
