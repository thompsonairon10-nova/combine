// Managed God's Eye View engine for JARVIS.
// Installs the actual MIT-licensed upstream (bilawalsidhu/gods-eye-view)
// into ~/.nova-cli/engines/gods-eye-view, runs its Vite engine on
// 127.0.0.1:17666 with base /jarvis/, and provides health checks,
// bounded recovery, shutdown, a command spool for the live HUD, and
// MCP discovery/calls against the engine's own MCP server.
// One manager inside the existing Nova-Powers worker; no new pairing.
import { spawn, spawnSync } from 'node:child_process';
import http from 'node:http';
import { existsSync, mkdirSync, openSync, closeSync, readFileSync, writeFileSync, renameSync, rmSync, appendFileSync, statSync, chmodSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { homedir } from 'node:os';
import { createHash } from 'node:crypto';
import { UPSTREAM } from './nova-jarvis-commands.mjs';

const HOME = homedir();
const STORE = join(HOME, '.nova-cli');
const LOG_DIR = join(STORE, 'logs');
const ENGINE_DIR = process.env.NOVA_JARVIS_ENGINE_DIR || join(STORE, 'engines', 'gods-eye-view');
const PORT = Math.max(1, Math.min(65535, Number(process.env.NOVA_JARVIS_ENGINE_PORT || 17666) || 17666));
const HOST = '127.0.0.1';
const BASE = '/jarvis/';
const ORIGIN = `http://${HOST}:${PORT}`;
const ENGINE_URL = `${ORIGIN}${BASE}`;
const MCP_URL = `${ORIGIN}/mcp`;
const PID_FILE = join(STORE, 'jarvis', 'engine.pid.json');
const META_FILE = join(STORE, 'jarvis', 'engine.json');
const SPOOL_FILE = join(STORE, 'jarvis', 'commands.jsonl');
const LOG_FILE = join(LOG_DIR, 'jarvis-engine.log');
const EXTERNAL_MCP_FILE = join(STORE, 'jarvis-mcp-servers.json');

let ownedChild = null;
let watchdogTimer = null;
let startingPromise = null;
let watchdogBusy = false;
let lastError = '';
let lastStartAt = 0;
let restartTimes = [];
let consecutiveUnhealthy = 0;

const nowIso = () => new Date().toISOString();
const sha = (s) => createHash('sha256').update(String(s)).digest('hex').slice(0, 16);

function ensureDirs() {
  try { mkdirSync(LOG_DIR, { recursive: true, mode: 0o700 }); } catch {}
  try { mkdirSync(join(STORE, 'jarvis'), { recursive: true, mode: 0o700 }); } catch {}
}

function readJsonFile(file, fallback = null) {
  try { return JSON.parse(readFileSync(file, 'utf8')); } catch { return fallback; }
}
function writeJsonFile(file, obj, mode = 0o600) {
  try {
    ensureDirs();
    mkdirSync(dirname(file), { recursive: true, mode: 0o700 });
    const tmp = `${file}.${process.pid}.${Date.now()}.tmp`;
    writeFileSync(tmp, JSON.stringify(obj, null, 2), { mode });
    renameSync(tmp, file);
  } catch {}
}

export function enginePaths() {
  return { engineDir: ENGINE_DIR, port: PORT, url: ENGINE_URL, mcpUrl: MCP_URL, pidFile: PID_FILE, metaFile: META_FILE, spoolFile: SPOOL_FILE, logFile: LOG_FILE };
}

export function installedInfo() {
  const meta = readJsonFile(META_FILE, null) || {};
  const hasPkg = existsSync(join(ENGINE_DIR, 'package.json'));
  const hasVite = existsSync(join(ENGINE_DIR, 'node_modules', 'vite', 'bin', 'vite.js'));
  const commit = (() => {
    try {
      const r = spawnSync('git', ['-C', ENGINE_DIR, 'rev-parse', 'HEAD'], { encoding: 'utf8', timeout: 5000 });
      if (r.status === 0) return String(r.stdout || '').trim();
    } catch {}
    return meta.commit || UPSTREAM.commit;
  })();
  return {
    installed: hasPkg && hasVite,
    hasPackage: hasPkg,
    hasVite,
    dir: ENGINE_DIR,
    commit: commit || UPSTREAM.commit,
    pinnedCommit: UPSTREAM.commit,
    license: UPSTREAM.license,
    repo: UPSTREAM.repo,
    installedAt: meta.installedAt || null,
  };
}

/** Install (or repair) the pinned upstream God's Eye View checkout and its build deps. */
export function installEngine({ force = false } = {}) {
  ensureDirs();
  try {
    if (force && existsSync(ENGINE_DIR)) rmSync(ENGINE_DIR, { recursive: true, force: true });
    if (!existsSync(join(ENGINE_DIR, 'package.json'))) {
      mkdirSync(dirname(ENGINE_DIR), { recursive: true, mode: 0o700 });
      const r = spawnSync('git', ['clone', '--depth', '1', UPSTREAM.repo, ENGINE_DIR], { encoding: 'utf8', timeout: 180_000 });
      if (r.status !== 0) {
        lastError = `engine install clone failed: ${String(r.stderr || r.stdout || r.error?.message || 'git clone error').slice(0, 200)}`;
        return { ok: false, error: lastError, paths: enginePaths() };
      }
    }
    // Pin the upstream commit when the shallow clone carries it; otherwise
    // fetch that exact commit and detach to it.
    try {
      const head = spawnSync('git', ['-C', ENGINE_DIR, 'rev-parse', 'HEAD'], { encoding: 'utf8', timeout: 5000 });
      if (String(head.stdout || '').trim() !== UPSTREAM.commit) {
        let f = spawnSync('git', ['-C', ENGINE_DIR, 'fetch', '--depth', '1', 'origin', UPSTREAM.commit], { encoding: 'utf8', timeout: 120_000 });
        if (f.status === 0) spawnSync('git', ['-C', ENGINE_DIR, 'checkout', '--detach', UPSTREAM.commit], { encoding: 'utf8', timeout: 30_000 });
      }
    } catch {}
    const viteBin = join(ENGINE_DIR, 'node_modules', 'vite', 'bin', 'vite.js');
    if (!existsSync(viteBin)) {
      const npm = spawnSync('npm', ['ci', '--no-audit', '--no-fund'], {
        cwd: ENGINE_DIR, encoding: 'utf8', timeout: 600_000,
        env: { ...process.env, PUPPETEER_SKIP_DOWNLOAD: '1', SHARP_IGNORE_GLOBAL_LIBVIPS: '1' },
      });
      if (npm.status !== 0 && !existsSync(viteBin)) {
        lastError = `engine install npm ci failed: ${String(npm.stderr || npm.stdout || npm.error?.message || 'npm error').slice(0, 200)}`;
        return { ok: false, error: lastError, paths: enginePaths() };
      }
    }
    const info = installedInfo();
    writeJsonFile(META_FILE, {
      upstream: UPSTREAM, commit: info.commit, installedAt: new Date().toISOString(),
      dir: ENGINE_DIR, license: UPSTREAM.license, note: 'MIT-licensed upstream code; third-party data/assets keep their own licenses (see THIRD_PARTY_NOTICES.md in the checkout).',
    });
    // Prove the checkout carries the upstream license file.
    const licenseOk = existsSync(join(ENGINE_DIR, 'LICENSE'));
    return { ok: true, engine: { ...info, licenseFilePresent: licenseOk }, paths: enginePaths() };
  } catch (e) {
    lastError = `engine install failed: ${String(e?.message || e).slice(0, 200)}`;
    return { ok: false, error: lastError, paths: enginePaths() };
  }
}

export function probeEngine(timeoutMs = 1500) {
  // Uses node:http on the loopback address directly: a mocked global fetch
  // (tests, offline sandboxes) must never impersonate the local engine.
  return new Promise((resolve) => {
    let settled = false;
    const done = (v) => { if (!settled) { settled = true; resolve(v); } };
    try {
      const req = http.get(ENGINE_URL, { headers: { accept: 'text/html' }, timeout: timeoutMs }, (res) => {
        let body = '';
        res.setEncoding('utf8');
        res.on('data', (c) => { if (body.length < 4000) body += c; });
        res.on('end', () => {
          const status = res.statusCode || 0;
          if (status < 200 || status >= 300) return done({ ok: false, status, error: `engine HTTP ${status}` });
          const low = body.toLowerCase();
          const looksLikePage = low.includes('<!doctype html') || low.includes('<html');
          done({ ok: looksLikePage, status, error: looksLikePage ? '' : 'engine answered without HTML' });
        });
        res.on('error', (e) => done({ ok: false, status: 0, error: String(e?.message || e).slice(0, 160) }));
      });
      req.on('timeout', () => { try { req.destroy(); } catch {} done({ ok: false, status: 0, error: 'engine health timed out' }); });
      req.on('error', (e) => done({ ok: false, status: 0, error: String(e?.message || e).slice(0, 160) }));
    } catch (e) {
      done({ ok: false, status: 0, error: String(e?.message || e).slice(0, 160) });
    }
  });
}

function pidAlive(pid) {
  const n = Number(pid);
  if (!Number.isInteger(n) || n <= 1) return false;
  try { process.kill(n, 0); return true; } catch { return false; }
}

function readStoredPid() { return readJsonFile(PID_FILE, null); }

function killPid(pid, signal = 'SIGTERM') {
  try { process.kill(Number(pid), signal); return true; } catch { return false; }
}

async function waitPortDown(ms = 5000) {
  const deadline = Date.now() + ms;
  while (Date.now() < deadline) {
    const p = await probeEngine(450);
    if (!p.ok) return true;
    await new Promise((r) => setTimeout(r, 300));
  }
  return false;
}

function startWatchdog() {
  if (watchdogTimer || process.env.NOVA_JARVIS_ENGINE_WATCHDOG === '0') return;
  watchdogTimer = setInterval(async () => {
    if (watchdogBusy || startingPromise) return;
    watchdogBusy = true;
    try {
      const p = await probeEngine(2500);
      if (p.ok) { consecutiveUnhealthy = 0; return; }
      consecutiveUnhealthy++;
      // Only recover an engine this store knows about (owned child or pid file).
      const stored = readStoredPid();
      if (!ownedChild && !(stored && pidAlive(stored.pid))) return;
      if (consecutiveUnhealthy < 2) return;
      consecutiveUnhealthy = 0;
      const now = Date.now();
      restartTimes = restartTimes.filter((t) => now - t < 5 * 60_000);
      if (restartTimes.length >= 3) {
        lastError = 'engine recovery paused after 3 restarts in 5 minutes';
        return;
      }
      restartTimes.push(now);
      await startEngine({ reason: 'watchdog-recovery', retries: 1 });
    } finally { watchdogBusy = false; }
  }, 20_000);
  try { watchdogTimer.unref?.(); } catch {}
}

function stopWatchdog() {
  if (watchdogTimer) { clearInterval(watchdogTimer); watchdogTimer = null; }
}

async function waitHealthy(ms = 30_000) {
  const deadline = Date.now() + ms;
  while (Date.now() < deadline) {
    const p = await probeEngine(1000);
    if (p.ok) return true;
    await new Promise((r) => setTimeout(r, 400));
  }
  return false;
}

async function spawnEngineOnce() {
  ensureDirs();
  const viteBin = join(ENGINE_DIR, 'node_modules', 'vite', 'bin', 'vite.js');
  if (!existsSync(viteBin)) {
    const inst = installEngine();
    if (!inst.ok) return { ok: false, error: inst.error };
  }
  // A stale process holding the port must be cleared before spawning.
  const stale = readStoredPid();
  if (stale && pidAlive(stale.pid)) {
    try { killPid(stale.pid, 'SIGTERM'); } catch {}
    if (!(await waitPortDown(3000))) { try { killPid(stale.pid, 'SIGKILL'); } catch {} await waitPortDown(2000); }
  }
  let logFd = 'ignore';
  try { logFd = openSync(LOG_FILE, 'a', 0o600); } catch {}
  const child = spawn(process.execPath, [
    viteBin, '--host', HOST, '--port', String(PORT), '--strictPort', '--base', BASE,
  ], {
    cwd: ENGINE_DIR,
    env: {
      ...process.env,
      NODE_OPTIONS: '--max-old-space-size=2048',
      BROWSER: 'none',
      NOVA_JARVIS_ENGINE: '1',
    },
    stdio: ['ignore', logFd, logFd],
    detached: false,
  });
  if (typeof logFd === 'number') { try { closeSync(logFd); } catch {} }
  ownedChild = child;
  child.once('exit', () => { if (ownedChild === child) ownedChild = null; });
  child.once('error', (e) => { lastError = `engine spawn failed: ${String(e?.message || e).slice(0, 160)}`; });
  const healthy = await waitHealthy(30_000);
  if (!healthy) {
    lastError = 'engine did not become healthy within 30s';
    try { child.kill('SIGTERM'); } catch {}
    await new Promise((r) => setTimeout(r, 600));
    if (pidAlive(child.pid)) { try { child.kill('SIGKILL'); } catch {} }
    if (ownedChild === child) ownedChild = null;
    return { ok: false, error: lastError };
  }
  writeJsonFile(PID_FILE, {
    pid: child.pid, port: PORT, startedAt: Date.now(), commit: installedInfo().commit,
    ownedByPid: process.pid, logFile: LOG_FILE,
  });
  return { ok: true, pid: child.pid };
}

/** Start the engine if needed (bounded attempts, recovery, adoption). */
export async function startEngine({ retries = 1, reason = 'start' } = {}) {
  if (startingPromise) return startingPromise;
  startingPromise = (async () => {
    lastStartAt = Date.now();
    const current = await probeEngine(1200);
    if (current.ok) {
      const stored = readStoredPid();
      startWatchdog();
      return { ok: true, engine: await healthEngine(), adopted: !ownedChild, reason };
    }
    const attempts = Math.max(1, Math.min(3, Number(retries) + 1 || 2));
    for (let i = 0; i < attempts; i++) {
      const r = await spawnEngineOnce();
      if (r.ok) {
        lastError = '';
        startWatchdog();
        return { ok: true, engine: await healthEngine(), reason };
      }
      lastError = r.error || lastError;
      await new Promise((r2) => setTimeout(r2, 800));
    }
    return { ok: false, error: lastError || 'engine failed to start', engine: await healthEngine(), reason };
  })();
  try { return await startingPromise; } finally { startingPromise = null; }
}

/** Stop the engine (owned child, or the PID recorded by another worker). */
export async function stopEngine() {
  stopWatchdog();
  const stored = readStoredPid();
  let killed = false;
  if (ownedChild) {
    try { ownedChild.kill('SIGTERM'); killed = true; } catch {}
  } else if (stored && pidAlive(stored.pid)) {
    killed = killPid(stored.pid, 'SIGTERM');
    if (killed) await new Promise((r) => setTimeout(r, 400));
  }
  if (stored && pidAlive(stored.pid)) {
    if (!(await waitPortDown(3000))) { try { killPid(stored.pid, 'SIGKILL'); } catch {} await waitPortDown(2000); }
  }
  if (ownedChild && pidAlive(ownedChild.pid)) {
    if (!(await waitPortDown(3000))) { try { ownedChild.kill('SIGKILL'); } catch {} await waitPortDown(1500); }
  }
  ownedChild = null;
  try { rmSync(PID_FILE, { force: true }); } catch {}
  const p = await probeEngine(800);
  return { ok: !p.ok, stopped: !p.ok, killed, engine: await healthEngine() };
}

export async function healthEngine() {
  const p = await probeEngine(1500);
  const stored = readStoredPid();
  const info = installedInfo();
  return {
    running: p.ok, healthy: p.ok, status: p.ok ? 'running' : 'stopped',
    pid: p.ok ? (ownedChild?.pid || stored?.pid || null) : null,
    port: PORT, url: ENGINE_URL, base: BASE, host: HOST,
    adopted: p.ok && !ownedChild,
    installed: info.installed, dir: info.dir, commit: info.commit, pinnedCommit: UPSTREAM.commit,
    license: UPSTREAM.license, repo: UPSTREAM.repo,
    lastError: p.ok ? '' : (lastError || p.error || ''),
    lastStartAt: lastStartAt ? new Date(lastStartAt).toISOString() : null,
    watch: {
      managed: Boolean(ownedChild), watchdog: Boolean(watchdogTimer),
      restartsLast5Min: restartTimes.filter((t) => Date.now() - t < 5 * 60_000).length,
      logFile: LOG_FILE,
    },
    generatedAt: nowIso(),
  };
}

export async function recoverEngine() {
  const h = await healthEngine();
  if (h.healthy) return { ok: true, engine: h, recovered: false };
  try { stopEngine(); } catch {}
  const started = await startEngine({ retries: 2, reason: 'recover' });
  return { ok: Boolean(started.ok), engine: await healthEngine(), recovered: Boolean(started.ok), error: started.error || '' };
}

export async function ensureEngine() {
  let h = await healthEngine();
  if (h.healthy) return { ok: true, engine: h };
  const started = await startEngine({ retries: 1, reason: 'ensure' });
  if (started.ok) return { ok: true, engine: started.engine };
  // One recovery pass; still down → honest failure.
  const rec = await recoverEngine();
  return { ok: rec.ok, engine: rec.engine, error: rec.ok ? '' : (rec.error || started.error || 'engine unavailable') };
}

// ---------- command spool (shared with the stream server / Android HUD) ----------

function readSpoolLines() {
  try {
    if (!existsSync(SPOOL_FILE)) return [];
    const st = statSync(SPOOL_FILE);
    if (st.size > 2_000_000) { // bounded: keep newest half
      const all = readFileSync(SPOOL_FILE, 'utf8').split('\n').filter(Boolean);
      const keep = all.slice(-2000).join('\n') + '\n';
      writeFileSync(SPOOL_FILE, keep, { mode: 0o600 });
    }
    return readFileSync(SPOOL_FILE, 'utf8').split('\n').filter(Boolean);
  } catch { return []; }
}

function latestSeqFromFile() {
  const lines = readSpoolLines();
  for (let i = lines.length - 1; i >= 0; i--) {
    try { const o = JSON.parse(lines[i]); if (Number.isFinite(o.seq)) return o.seq; } catch {}
  }
  return 0;
}

export function appendCommand({ text = '', parsed = null, context = null, source = 'nova', say = '' } = {}) {
  ensureDirs();
  const seq = latestSeqFromFile() + 1;
  const rec = {
    seq, ts: Date.now(), source: String(source || 'nova').slice(0, 40),
    text: String(text || '').slice(0, 600), parsed, context: context || null,
    say: String(say || '').slice(0, 1000),
  };
  try {
    appendFileSync(SPOOL_FILE, JSON.stringify(rec) + '\n', { mode: 0o600 });
    try { chmodSync(SPOOL_FILE, 0o600); } catch {}
  } catch {}
  return rec;
}

export function readCommands(after = 0, limit = 50) {
  const lines = readSpoolLines();
  const out = [];
  let seq = Number(after) || 0;
  for (const line of lines) {
    let o; try { o = JSON.parse(line); } catch { continue; }
    if (!o || !Number.isFinite(o.seq)) continue;
    if (o.seq > seq) seq = o.seq;
    if (o.seq > (Number(after) || 0)) out.push(o);
  }
  return { seq, commands: out.slice(-Math.max(1, Math.min(100, Number(limit) || 50))) };
}

// ---------- upstream MCP discovery + calls ----------

async function postJsonRpc(url, payload, { token = '', sessionId = '', timeoutMs = 8000 } = {}) {
  const headers = {
    'content-type': 'application/json',
    accept: 'application/json, text/event-stream',
    ...(token ? { authorization: `Bearer ${token}` } : {}),
    ...(sessionId ? { 'mcp-session-id': sessionId } : {}),
  };
  const res = await fetch(url, { method: 'POST', headers, body: JSON.stringify(payload), signal: AbortSignal.timeout(timeoutMs) });
  const sid = res.headers.get('mcp-session-id') || sessionId || '';
  const text = await res.text();
  let json = null;
  try { json = JSON.parse(text); } catch {
    // SSE answer: take the last data: line that carries JSON-RPC.
    const datas = text.split(/\r?\n/).filter((l) => l.startsWith('data:')).map((l) => l.slice(5).trim());
    for (let i = datas.length - 1; i >= 0; i--) { try { json = JSON.parse(datas[i]); break; } catch {} }
  }
  return { status: res.status, ok: res.ok, json, sessionId: sid };
}

function safeServerList() {
  const raw = process.env.NOVA_JARVIS_MCP_SERVERS || '';
  let list = [];
  if (raw.trim()) {
    try { const j = JSON.parse(raw); if (Array.isArray(j)) list = j; } catch {}
  }
  try {
    const f = readJsonFile(EXTERNAL_MCP_FILE, null);
    if (Array.isArray(f)) list = list.concat(f);
    else if (f && Array.isArray(f.servers)) list = list.concat(f.servers);
  } catch {}
  return list.filter((s) => s && typeof s.name === 'string' && typeof s.url === 'string')
    .slice(0, 12)
    .map((s) => ({ name: s.name, url: s.url, token: typeof s.token === 'string' ? s.token : '' }));
}

async function discoverOneServer(name, url, token, kind) {
  try {
    const init = await postJsonRpc(url, { jsonrpc: '2.0', id: 1, method: 'initialize', params: { protocolVersion: '2025-03-26', capabilities: {}, clientInfo: { name: 'nova-jarvis', version: '1.0' } } }, { token, timeoutMs: 6000 });
    if (!init.ok || !init.json || init.json.error) {
      return { name, url, kind, reachable: false, error: `initialize failed (${init.status}${init.json?.error ? ': ' + String(init.json.error.message || '').slice(0, 120) : ''})`, tools: [] };
    }
    const sid = init.sessionId || '';
    try {
      await postJsonRpc(url, { jsonrpc: '2.0', method: 'notifications/initialized' }, { token, sessionId: sid, timeoutMs: 3000 });
    } catch {}
    const list = await postJsonRpc(url, { jsonrpc: '2.0', id: 2, method: 'tools/list', params: {} }, { token, sessionId: sid, timeoutMs: 8000 });
    const tools = Array.isArray(list.json?.result?.tools) ? list.json.result.tools.map((t) => ({ name: t.name, description: String(t.description || '').slice(0, 160) })) : [];
    return { name, url, kind, reachable: true, toolCount: tools.length, tools: tools.slice(0, 60) };
  } catch (e) {
    return { name, url, kind, reachable: false, error: String(e?.message || e).slice(0, 160), tools: [] };
  }
}

/** Discover the upstream engine's own MCP server plus configured external MCP servers. */
export async function discoverMcp() {
  const servers = [];
  const h = await healthEngine();
  if (h.healthy) {
    servers.push(await discoverOneServer("God's Eye View engine", MCP_URL, '', 'engine'));
  } else {
    servers.push({ name: "God's Eye View engine", url: MCP_URL, kind: 'engine', reachable: false, error: 'engine not running', tools: [] });
  }
  for (const ext of safeServerList()) {
    servers.push(await discoverOneServer(ext.name, ext.url, ext.token, 'external'));
  }
  return { ok: true, servers, discoveredAt: nowIso() };
}

/** Call one tool on the engine's MCP server or a configured external JARVIS MCP server. */
export async function callMcpTool({ server = 'engine', tool = '', arguments: toolArgs = {}, input = '', timeoutMs = 20_000 } = {}) {
  const wanted = String(server || 'engine').toLowerCase();
  let target = null;
  if (wanted === 'engine' || wanted === "god's eye view engine" || wanted === 'gods-eye-view') {
    const h = await healthEngine();
    if (!h.healthy) return { ok: false, error: 'engine not running' };
    target = { name: "God's Eye View engine", url: MCP_URL, token: '' };
  } else {
    const found = safeServerList().find((s) => s.name.toLowerCase() === wanted);
    if (!found) return { ok: false, error: `unknown MCP server "${String(server).slice(0, 60)}" — run mcp_discover first` };
    target = found;
  }
  if (!tool) return { ok: false, error: 'tool is required' };
  let args = (toolArgs && typeof toolArgs === 'object' && !Array.isArray(toolArgs)) ? { ...toolArgs } : {};
  if (input && typeof input === 'string' && !Object.keys(args).length) {
    // Upstream tools commonly take a natural-language request/query; add common field names.
    args = { query: input, request: input, question: input };
  }
  try {
    const init = await postJsonRpc(target.url, { jsonrpc: '2.0', id: 1, method: 'initialize', params: { protocolVersion: '2025-03-26', capabilities: {}, clientInfo: { name: 'nova-jarvis', version: '1.0' } } }, { token: target.token, timeoutMs: 8000 });
    const sid = init.sessionId || '';
    try { await postJsonRpc(target.url, { jsonrpc: '2.0', method: 'notifications/initialized' }, { token: target.token, sessionId: sid, timeoutMs: 3000 }); } catch {}
    const r = await postJsonRpc(target.url, { jsonrpc: '2.0', id: 3, method: 'tools/call', params: { name: String(tool), arguments: args } }, { token: target.token, sessionId: sid, timeoutMs: Math.max(1000, Math.min(60_000, Number(timeoutMs) || 20_000)) });
    if (!r.json || r.json.error) return { ok: false, error: `MCP call failed (${r.status}): ${String(r.json?.error?.message || 'no answer').slice(0, 200)}` };
    const result = r.json.result || {};
    const content = Array.isArray(result.content) ? result.content.map((c) => String(c?.text || '')).join('\n').slice(0, 12_000) : '';
    return { ok: !result.isError, server: target.name, tool: String(tool), isError: Boolean(result.isError), content: content.slice(0, 12_000), structured: result.structuredContent || null };
  } catch (e) {
    return { ok: false, error: `${target.name} MCP call failed: ${String(e?.message || e).slice(0, 200)}` };
  }
}

// Keep the owned engine alive for the life of the worker; never leave an orphan on exit.
process.once('exit', () => {
  try {
    if (ownedChild && pidAlive(ownedChild.pid)) { try { ownedChild.kill('SIGTERM'); } catch {} }
  } catch {}
});

export const ENGINE_CONSTANTS = Object.freeze({ host: HOST, port: PORT, base: BASE, origin: ORIGIN, url: ENGINE_URL, mcpUrl: MCP_URL, engineDir: ENGINE_DIR });
