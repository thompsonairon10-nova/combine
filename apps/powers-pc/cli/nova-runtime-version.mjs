/**
 * Nova runtime version awareness (deterministic, model-independent).
 *
 * Captures, at module load, the identity of the code THIS process is
 * actually running: pid, start time, main script path, git HEAD of the
 * source tree, and SHA-256 of the key modules as loaded. Later
 * assessments re-hash the files on disk and compare — so a long-lived
 * terminal still executing yesterday's code is provably "stale"
 * instead of being mistaken for a defect in current source.
 *
 * Also: duplicate-implementation detection across repo copies,
 * repair-revision lookup (was this already fixed after the loaded
 * revision?), and restart-safety assessment (busy/background/saved
 * work) so runtime replacement never loses a task silently.
 */
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync, readFileSync, readdirSync, statSync } from 'node:fs';
import { dirname, join, resolve, basename } from 'node:path';
import { homedir } from 'node:os';
import { fileURLToPath } from 'node:url';

export const WATCHED_MODULES = Object.freeze([
  'nova-powers.mjs',
  'nova-tools.mjs',
  'nova-recovery.mjs',
  'nova-self-heal.mjs',
  'nova-capabilities.mjs',
  'nova-context-manager.mjs',
  'nova-work.mjs',
  'nova-engines.mjs',
  'nova-runtime-version.mjs',
]);

export function defaultRootDir() {
  return dirname(fileURLToPath(import.meta.url));
}

export function hashFileText(text) {
  return createHash('sha256').update(String(text), 'utf8').digest('hex');
}

export function hashFile(path) {
  try {
    return createHash('sha256').update(readFileSync(path)).digest('hex');
  } catch {
    return null;
  }
}

export function hashModules(rootDir, names = WATCHED_MODULES) {
  const out = {};
  for (const name of names) {
    const h = hashFile(join(rootDir, name));
    if (h) out[name] = h;
  }
  return out;
}

function git(args, cwd, timeoutMs = 3000) {
  try {
    return execFileSync('git', args, {
      cwd, encoding: 'utf8', timeout: timeoutMs, maxBuffer: 1024 * 1024,
      stdio: ['ignore', 'pipe', 'pipe'],
    }).trim();
  } catch {
    return null;
  }
}

export function gitHead(rootDir) {
  return git(['rev-parse', 'HEAD'], rootDir);
}

function gitDirtyCount(rootDir) {
  const out = git(['status', '--porcelain'], rootDir, 5000);
  if (out === null) return null;
  return out ? out.split('\n').filter(Boolean).length : 0;
}

/**
 * Capture the identity of the code loaded in THIS process. Called at
 * module import (module-level `loadedIdentity` below) and exported for
 * tests / explicit capture with a chosen root.
 */
export function captureRuntimeIdentity({ rootDir = defaultRootDir(), mainPath = null } = {}) {
  return {
    pid: process.pid,
    startedAt: new Date().toISOString(),
    argvPath: mainPath || process.argv?.[1] || null,
    rootDir,
    gitHead: gitHead(rootDir),
    gitDirtyCount: gitDirtyCount(rootDir),
    moduleHashes: hashModules(rootDir),
  };
}

// Captured once, when this module first loads (≈ process start for the
// CLI, which imports it at startup). Later disk changes cannot rewrite
// what this process actually loaded.
export const loadedIdentity = captureRuntimeIdentity();

function shortSha(sha) {
  return sha ? String(sha).slice(0, 8) : null;
}

/**
 * Compare a captured identity against the files/revision now on disk.
 * stale=true when any watched module's bytes changed since load, or
 * git HEAD moved. verdict distinguishes the cases for reporting.
 */
export function assessFreshness(identity = loadedIdentity, { rootDir = null } = {}) {
  const dir = rootDir || identity.rootDir || defaultRootDir();
  const now = hashModules(dir, Object.keys(identity.moduleHashes || {}));
  const changedFiles = [];
  const missingFiles = [];
  for (const [name, loadedHash] of Object.entries(identity.moduleHashes || {})) {
    if (!(name in now)) missingFiles.push(name);
    else if (now[name] !== loadedHash) changedFiles.push(name);
  }
  const diskHead = gitHead(dir);
  const headMoved = !!(identity.gitHead && diskHead && identity.gitHead !== diskHead);
  const stale = changedFiles.length > 0 || missingFiles.length > 0 || headMoved;
  return {
    stale,
    verdict: stale ? 'stale-runtime' : 'current',
    loadedHead: identity.gitHead || null,
    diskHead: diskHead || null,
    loadedHeadShort: shortSha(identity.gitHead),
    diskHeadShort: shortSha(diskHead),
    headMoved,
    changedFiles,
    missingFiles,
    checkedAt: new Date().toISOString(),
  };
}

let _freshnessCache = null;
let _freshnessKey = '';
let _freshnessAt = 0;
const FRESHNESS_TTL_MS = 5000;

/** Cached freshness for hot paths (status bar). */
export function assessFreshnessCached(identity = loadedIdentity, opts = {}) {
  const key = `${identity.pid}|${identity.gitHead || ''}|${identity.rootDir || ''}`;
  if (_freshnessCache && _freshnessKey === key && Date.now() - _freshnessAt < FRESHNESS_TTL_MS) {
    return _freshnessCache;
  }
  const result = assessFreshness(identity, opts);
  _freshnessKey = key;
  _freshnessCache = result;
  _freshnessAt = Date.now();
  return result;
}

/** One-line human description of a freshness verdict (boot/status/guard). */
export function describeRuntimeFreshness(freshness) {
  const f = freshness || {};
  if (!f.stale) return `runtime current @ ${f.loadedHeadShort || 'unknown'}`;
  const changed = [...(f.changedFiles || []), ...(f.missingFiles || [])];
  return `STALE runtime (loaded ${f.loadedHeadShort || 'unknown'} → disk ${f.diskHeadShort || 'unknown'}${changed.length ? `, changed: ${changed.join(', ')}` : ''}) — restart to load current code`;
}

/**
 * Was a defect already repaired after the loaded revision? Checks git
 * history loadedHead..HEAD for commits touching `paths` (and optionally
 * matching `keywords` in the subject). Purely advisory: it tells the
 * debugger "restart / re-check on current code before repairing".
 */
export function findRepairRevision({ loadedHead = null, keywords = [], paths = [], rootDir = defaultRootDir() } = {}) {
  const diskHead = gitHead(rootDir);
  if (!loadedHead || !diskHead || loadedHead === diskHead) {
    return {
      alreadyFixedLikely: false,
      commits: [],
      loadedHead: loadedHead || null,
      diskHead,
      reason: !loadedHead ? 'no loaded revision recorded' : 'runtime is at current revision — defect is in current source',
    };
  }
  const args = ['log', '--oneline', `${loadedHead}..HEAD`];
  if (paths.length) args.push('--', ...paths);
  const out = git(args, rootDir, 8000);
  const commits = (out ? out.split('\n').filter(Boolean) : []).map(line => {
    const sp = line.indexOf(' ');
    return { sha: sp > 0 ? line.slice(0, sp) : line, subject: sp > 0 ? line.slice(sp + 1) : line };
  });
  const kw = keywords.map(k => String(k).toLowerCase()).filter(Boolean);
  const matched = kw.length
    ? commits.filter(c => kw.some(k => c.subject.toLowerCase().includes(k)))
    : commits;
  return {
    alreadyFixedLikely: matched.length > 0,
    commits: matched,
    allCommitsSinceLoad: commits.length,
    loadedHead,
    diskHead,
    reason: matched.length
      ? `${matched.length} commit(s) since the loaded revision touch this area — restart/re-check before repairing`
      : 'no commits since the loaded revision touch this area',
  };
}

/**
 * Duplicate-implementation audit across repo copies. For each watched
 * module (plus any extra names), hash every candidate root and report
 * identical / diverged / missing per location.
 */
export function findDuplicateImplementations(roots = [], names = WATCHED_MODULES) {
  const modules = {};
  for (const name of names) {
    const locations = roots.map(root => {
      const path = join(root.dir, name);
      return {
        label: root.label,
        dir: root.dir,
        path,
        exists: existsSync(path),
        sha256: existsSync(path) ? hashFile(path) : null,
      };
    });
    const hashes = new Set(locations.filter(l => l.sha256).map(l => l.sha256));
    modules[name] = {
      locations,
      verdict: hashes.size === 0 ? 'absent-everywhere' : hashes.size === 1 ? 'identical' : 'diverged',
    };
  }
  return { roots: roots.map(r => r.label), modules };
}

/**
 * Restart safety: a runtime replacement (process restart) must never
 * silently lose work. Pure assessment from caller-supplied state.
 */
export function assessRestartSafety({ busy = false, backgroundRunning = [], savedJobs = 0, pendingApprovals = 0 } = {}) {
  const reasons = [];
  if (busy) reasons.push('a foreground turn is currently executing');
  const bg = Array.isArray(backgroundRunning) ? backgroundRunning.length : Number(backgroundRunning || 0);
  if (bg > 0) reasons.push(`${bg} background job(s) still running`);
  if (savedJobs > 0) reasons.push(`${savedJobs} saved job(s) await reconciliation (checkpointed — recovery resumes them)`);
  if (pendingApprovals > 0) reasons.push(`${pendingApprovals} pending approval(s) would be dropped`);
  return {
    safe: reasons.length === 0,
    requiresCheckpoint: savedJobs > 0 || bg > 0,
    reasons,
  };
}

/**
 * Nova process discovery: find running Nova node processes and judge,
 * per process, whether files on disk changed after it started
 * (staleLikely). Exact hash verdicts apply to THIS process
 * (assessFreshness); other processes get the start-time heuristic —
 * it cannot prove which bytes they loaded, only that the bytes on
 * disk are no longer (only) what a process started then would load.
 */
const NOVA_PROCESS_RE = /(?:^|[/\s])(nova-powers|nova-powers-mcp|nova-stream-server|nova-sister-worker|fancy-server|nova-powers-server)\.mjs(?=\s|$)/;

function parsePsLstart(text) {
  const ms = Date.parse(text);
  return Number.isFinite(ms) ? ms : null;
}

function processCwd(pid) {
  try {
    const out = execFileSync('lsof', ['-a', '-p', String(pid), '-d', 'cwd', '-Fn'], {
      encoding: 'utf8', timeout: 2000, stdio: ['ignore', 'pipe', 'pipe'],
    });
    const line = out.split('\n').find(l => l.startsWith('n'));
    return line ? line.slice(1) : null;
  } catch {
    return null;
  }
}

export function inspectRunningProcesses({ includeSelf = true } = {}) {
  let out = '';
  try {
    out = execFileSync('ps', ['-axo', 'pid=,lstart=,args='], {
      encoding: 'utf8', timeout: 8000, maxBuffer: 8 * 1024 * 1024,
      stdio: ['ignore', 'pipe', 'pipe'],
    });
  } catch {
    return { ok: false, error: 'ps unavailable', processes: [] };
  }
  const processes = [];
  for (const line of out.split('\n')) {
    const tokens = line.trim().split(/\s+/).filter(Boolean);
    if (tokens.length < 7) continue;
    const pid = Number(tokens[0]);
    if (!Number.isInteger(pid) || pid < 1) continue;
    // lstart = 5 tokens: weekday month day time year; rest is the command.
    const lstart = tokens.slice(1, 6).join(' ');
    const command = tokens.slice(6).join(' ');
    if (!NOVA_PROCESS_RE.test(command)) continue;
    const isSelf = pid === process.pid;
    if (isSelf && !includeSelf) continue;
    const startedMs = parsePsLstart(lstart);
    const cwd = isSelf ? process.cwd() : processCwd(pid);
    const scriptToken = command.split(/\s+/).find(t => /\.mjs(?=$|\s)/.test(t) && NOVA_PROCESS_RE.test(t)) || null;
    let scriptPath = null;
    let rootDir = null;
    if (scriptToken) {
      scriptPath = scriptToken.startsWith('/') ? scriptToken : (cwd ? resolve(cwd, scriptToken) : scriptToken);
      rootDir = dirname(scriptPath);
    }
    const changedSinceStart = [];
    if (startedMs && scriptPath) {
      try {
        if (statSync(scriptPath).mtimeMs > startedMs) changedSinceStart.push(basename(scriptPath));
      } catch { /* script vanished mid-scan */ }
    }
    if (startedMs && rootDir) {
      for (const name of WATCHED_MODULES) {
        try {
          const st = statSync(join(rootDir, name));
          if (st.mtimeMs > startedMs) changedSinceStart.push(name);
        } catch { /* absent module: not evidence of staleness */ }
      }
    }
    const changedUnique = [...new Set(changedSinceStart)];
    processes.push({
      pid,
      self: isSelf,
      startedAt: startedMs ? new Date(startedMs).toISOString() : lstart,
      cwd,
      scriptPath,
      scriptName: scriptToken ? basename(scriptToken) : null,
      rootDir,
      command: command.slice(0, 300),
      changedSinceStart: changedUnique,
      staleLikely: changedUnique.length > 0,
      note: isSelf
        ? 'this process — exact verdict from assessFreshness'
        : changedUnique.length
          ? `${changedUnique.length} watched module(s) changed on disk after this process started`
          : 'no watched module changed after start (heuristic only)',
    });
  }
  processes.sort((a, b) => a.pid - b.pid);
  return { ok: true, count: processes.length, processes };
}

/** NovaPhone manifest version (the phone-side runtime revision). */
export function readPhoneManifest(novaRoot = join(homedir(), 'nova')) {
  const path = join(novaRoot, 'project', 'AndroidManifest.xml');
  try {
    const text = readFileSync(path, 'utf8');
    const code = text.match(/android:versionCode="(\d+)"/);
    const name = text.match(/android:versionName="([^"]+)"/);
    return { found: true, path, versionCode: code ? Number(code[1]) : null, versionName: name ? name[1] : null };
  } catch {
    return { found: false, path, versionCode: null, versionName: null };
  }
}

/** Candidate duplicate-implementation roots across the three repos. */
export function candidateDuplicateRoots() {
  const home = homedir();
  const combineRoot = process.env.NOVA_COMBINE_ROOT || join(home, 'combine');
  const candidates = [
    { label: 'nova-powers-cli (standalone)', dir: defaultRootDir() },
    { label: 'combine-cli', dir: join(combineRoot, 'apps', 'powers-pc', 'cli') },
    { label: 'combine-top-level (retirement audit)', dir: join(combineRoot, 'apps', 'powers-pc') },
    { label: 'nova-powers-cli-alt', dir: join(home, 'Nova-Powers-CLI') },
  ];
  const seen = new Set();
  return candidates.filter(c => {
    if (seen.has(c.dir)) return false;
    seen.add(c.dir);
    return existsSync(c.dir);
  });
}

/**
 * Full runtime report: this process's identity + exact freshness,
 * every Nova process on the box, duplicate implementations across
 * repos, and the phone manifest revision. Restart safety is supplied
 * by the caller (only the controller knows busy/background state).
 */
export function buildRuntimeReport({ identity = loadedIdentity, includeProcesses = true, includeDuplicates = true, restartState = null } = {}) {
  const freshness = assessFreshness(identity);
  return {
    ok: true,
    identity: {
      pid: identity.pid,
      startedAt: identity.startedAt,
      argvPath: identity.argvPath,
      rootDir: identity.rootDir,
      gitHead: identity.gitHead || null,
      gitHeadShort: shortSha(identity.gitHead),
      gitDirtyCount: identity.gitDirtyCount ?? null,
      modulesWatched: Object.keys(identity.moduleHashes || {}),
    },
    freshness,
    description: describeRuntimeFreshness(freshness),
    processes: includeProcesses ? inspectRunningProcesses() : null,
    duplicates: includeDuplicates ? findDuplicateImplementations(candidateDuplicateRoots()) : null,
    phone: readPhoneManifest(),
    restartSafety: restartState ? assessRestartSafety(restartState) : null,
    checkedAt: new Date().toISOString(),
  };
}

/**
 * Post-restart verification (pure): after an AUTHORIZED restart, prove
 * the new process loaded the expected revision, backends answer, and
 * checkpointed work was recovered. Never restarts anything itself.
 */
export function verifyRestartOutcome({ identity = loadedIdentity, freshness = null, services = [], recoveredCheckpoints = 0, expectedHead = null } = {}) {
  const fresh = freshness || assessFreshness(identity);
  const problems = [];
  if (fresh.stale) problems.push(`runtime still stale: ${describeRuntimeFreshness(fresh)}`);
  const expectedMatches = expectedHead ? (identity.gitHead === expectedHead) : null;
  if (expectedHead && !expectedMatches) {
    problems.push(`loaded revision ${shortSha(identity.gitHead) || 'unknown'} does not match expected ${shortSha(expectedHead) || expectedHead}`);
  }
  const list = Array.isArray(services) ? services : [];
  const down = list.filter(s => !(s && (s.up === true || s.status === 200 || s.ok === true))).map(s => s?.name || s?.url || 'unknown');
  if (down.length) problems.push(`backend(s) not answering: ${down.join(', ')}`);
  const recovered = Number(recoveredCheckpoints || 0);
  return {
    ok: problems.length === 0,
    loadedCurrent: !fresh.stale,
    expectedHeadMatches: expectedMatches,
    loadedHeadShort: shortSha(identity.gitHead),
    diskHeadShort: fresh.diskHeadShort || null,
    services: { checked: list.length, up: list.length - down.length, down },
    checkpointRecovery: {
      recovered,
      note: recovered > 0
        ? `${recovered} checkpointed job(s) recovered/resumed after restart`
        : 'no checkpointed jobs awaited recovery (connection continuity: checkpoints intact on disk)',
    },
    problems,
    verdict: problems.length === 0 ? 'restart-verified' : 'restart-not-verified',
  };
}
