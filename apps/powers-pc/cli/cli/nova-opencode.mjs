// Nova -> OpenCode tool backend (owner order 2026-12-14: "make it
// like antigravity"). Drives the local OpenCode CLI (`opencode run`)
// from Nova-Powers so Sister can delegate work to an OpenCode agent
// session. The reverse direction already exists: OpenCode config
// registers the `powers` remote MCP server (127.0.0.1:17658), so
// OpenCode sessions can call Nova-Powers tools directly.
// Approval is gated by the caller in nova-powers.mjs (ask/send/new).
// No --auto flag is ever passed: OpenCode permission config decides.
import { spawn } from 'node:child_process';
import { existsSync, readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { homedir } from 'node:os';
import { fileURLToPath } from 'node:url';
import { randomBytes } from 'node:crypto';

const HOME = homedir();
const CLI_DIR = dirname(fileURLToPath(import.meta.url));
const REPO = dirname(CLI_DIR);
const BIN_CANDIDATE = join(HOME, '.opencode', 'bin', 'opencode');
const BIN = existsSync(BIN_CANDIDATE) ? BIN_CANDIDATE : 'opencode';
const SERVE_URL = process.env.OPENCODE_SERVE_URL || 'http://127.0.0.1:4096';
const SESSIONS_FILE = join(HOME, '.nova-cli', 'opencode-sessions.json');
const OC_CONFIG = join(HOME, '.config', 'opencode', 'opencode.json');

function runOc(args, timeoutMs = 30000, opts = {}) {
  // Async spawn (was spawnSync, which froze the event loop for the full
  // timeout and could not be cancelled). opts.signal: adapter-native
  // cancellation — SIGTERM via spawn signal, SIGKILL escalation,
  // acknowledgement via cancelled:true.
  return new Promise((resolve) => {
    let stdout = '';
    let stderr = '';
    let settled = false;
    let timedOut = false;
    let cancelled = false;
    const signal = opts.signal || null;
    if (signal?.aborted) { resolve({ rc: -1, stdout, stderr, error: 'cancelled', cancelled: true }); return; }
    let timer = null;
    let killTimer = null;
    const onAbort = () => {
      cancelled = true;
      try { child.stdin?.end?.(); } catch {}
      try { child.kill('SIGTERM'); } catch {}
      killTimer = setTimeout(() => { try { child.kill('SIGKILL'); } catch {} }, 2000);
      killTimer.unref?.();
    };
    const finish = (result) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      if (killTimer && child.exitCode !== null) clearTimeout(killTimer);
      try { signal?.removeEventListener?.('abort', onAbort); } catch {}
      const wasAborted = cancelled || !!signal?.aborted;
      resolve(wasAborted ? { ...result, error: 'cancelled', cancelled: true } : result);
    };
    const child = spawn(BIN, args, {
      cwd: REPO,
      env: { ...process.env, PATH: `${join(HOME, '.local', 'bin')}:${join(HOME, '.opencode', 'bin')}:${process.env.PATH || ''}` },
      stdio: ['ignore', 'pipe', 'pipe'],
      ...(signal ? { signal } : {}),
    });
    timer = setTimeout(() => { timedOut = true; try { child.kill('SIGKILL'); } catch {} }, timeoutMs);
    timer.unref?.();
    signal?.addEventListener?.('abort', onAbort, { once: true });
    child.stdout?.on('data', (chunk) => { stdout += chunk.toString(); if (stdout.length > 16 * 1024 * 1024) { try { child.kill('SIGKILL'); } catch {} } });
    child.stderr?.on('data', (chunk) => { stderr += chunk.toString(); });
    child.once('error', (err) => finish({ rc: -1, stdout, stderr, error: cancelled ? 'cancelled' : String(err?.message || err), cancelled }));
    child.once('close', (code) => finish({ rc: typeof code === 'number' ? code : -1, stdout, stderr, error: cancelled ? 'cancelled' : timedOut ? `timeout after ${timeoutMs}ms` : '' }));
  });
}

function loadAliases() {
  try {
    const d = JSON.parse(readFileSync(SESSIONS_FILE, 'utf8'));
    return (d && typeof d === 'object' && d.aliases && typeof d.aliases === 'object') ? d.aliases : {};
  } catch { return {}; }
}
function saveAlias(name, rec) {
  try {
    const aliases = loadAliases();
    aliases[String(name)] = rec;
    mkdirSync(dirname(SESSIONS_FILE), { recursive: true });
    writeFileSync(SESSIONS_FILE, JSON.stringify({ aliases }, null, 2) + '\n', { mode: 0o600 });
  } catch {}
}

async function serveHealth() {
  try {
    const r = await fetch(`${SERVE_URL}/global/health`, { signal: AbortSignal.timeout(5000) });
    if (!r.ok) return { ok: false, status: r.status };
    const body = await r.json().catch(() => null);
    return { ok: true, version: body?.version || null, healthy: body?.healthy ?? null };
  } catch (e) {
    return { ok: false, error: String(e?.message || e).slice(0, 120) };
  }
}

async function statusAction() {
  const ver = await runOc(['--version'], 15000);
  let powersMcp = false;
  try {
    const cfg = JSON.parse(readFileSync(OC_CONFIG, 'utf8'));
    powersMcp = Boolean(cfg?.mcp?.servers?.powers);
  } catch {}
  const health = await serveHealth();
  return {
    ok: true,
    action: 'status',
    opencode: {
      bin: BIN,
      version: (ver.stdout || ver.stderr || '').trim().split('\n')[0].slice(0, 80),
      installed: ver.rc === 0,
    },
    serve: { url: SERVE_URL, ...health },
    openCodeHasPowersMcp: powersMcp,
  };
}

async function metadataAction() {
  const r = await runOc(['session', 'list'], 30000);
  let text = (r.stdout || r.stderr || '').trim();
  if (r.rc !== 0 || !text) {
    try {
      const resp = await fetch(`${SERVE_URL}/session`, { signal: AbortSignal.timeout(10000) });
      if (resp.ok) {
        const arr = await resp.json();
        text = (Array.isArray(arr) ? arr : []).slice(0, 20).map((s) => `${s.id} ${s.title || ''}`.trim()).join('\n');
      }
    } catch {}
  }
  return { ok: true, action: 'metadata', sessionsText: text.slice(0, 4000), aliases: loadAliases() };
}

function extractRunOutput(stdout) {
  const texts = [];
  let sessionId = '';
  for (const line of String(stdout || '').split('\n')) {
    const t = line.trim();
    if (!t.startsWith('{')) continue;
    try {
      const ev = JSON.parse(t);
      if (!sessionId && typeof ev.sessionID === 'string') sessionId = ev.sessionID;
      if (!sessionId && typeof ev.sessionId === 'string') sessionId = ev.sessionId;
      const part = ev.part || ev;
      if (part && typeof part.text === 'string' && part.type === 'text') texts.push(part.text);
      else if (typeof ev.text === 'string' && ev.type === 'text') texts.push(ev.text);
    } catch {}
  }
  let text = texts.join('').trim();
  if (!text) {
    // Fallback: last non-JSON lines of stdout.
    const plain = String(stdout || '').split('\n').filter((l) => l.trim() && !l.trim().startsWith('{'));
    text = plain.join('\n').trim();
  }
  return { text, sessionId };
}

async function runTurn(act, actionName, opts = {}) {
  const prompt = String(act.prompt || act.text || act.task || '').trim();
  if (!prompt) return { ok: false, error: `opencode ${actionName} needs a prompt.` };
  if (prompt.length > 8000) return { ok: false, error: 'Prompt too long (max 8000 chars).' };
  const timeoutMs = Math.max(10000, Math.min(900000, Number(act.timeoutMs || act.timeout || 45000) || 45000));
  const args = ['run', '--format', 'json', prompt];
  const aliases = loadAliases();
  let sessionId = '';
  if (actionName === 'new') {
    sessionId = `nova-${randomBytes(4).toString('hex')}`;
    args.push('--session', sessionId);
    if (act.title || act.label || act.session) args.push('--title', String(act.title || act.label || act.session).slice(0, 100));
  } else if (actionName === 'send') {
    const target = String(act.session || act.conversation || act.sessionAlias || '');
    sessionId = aliases[target]?.sessionId || target;
    if (!sessionId) {
      return { ok: false, error: 'send needs session (or a saved alias from `new`). Known aliases: ' + (Object.keys(aliases).join(', ') || '(none)') };
    }
    args.push('--session', sessionId);
    if (act.fork === true) args.push('--fork');
  }
  if (act.model) args.push('--model', String(act.model).slice(0, 120));
  if (act.archived === true) args.push('--archived');
  const r = await runOc(args, timeoutMs + 30000, opts);
  if (r.cancelled) return { ok: false, action: actionName, cancelled: true, error: 'cancelled' };
  const { text, sessionId: outSid } = extractRunOutput(r.stdout);
  if (r.rc !== 0 && !text) {
    return { ok: false, action: actionName, error: `opencode run exited ${r.rc}${r.error ? ' (' + r.error.slice(0, 120) + ')' : ''}: ${(r.stderr || r.stdout || '').trim().split('\n').filter(Boolean)[0]?.slice(0, 240) || 'no output'}` };
  }
  const finalSid = outSid || sessionId;
  if (actionName === 'new') {
    const alias = String(act.label || act.session || act.alias || '').trim();
    if (alias && finalSid) saveAlias(alias, { sessionId: finalSid, createdAt: new Date().toISOString(), label: alias });
  }
  if (actionName === 'ask' && finalSid && (act.label || act.session)) {
    saveAlias(String(act.label || act.session), { sessionId: finalSid, createdAt: new Date().toISOString(), label: String(act.label || act.session) });
  }
  return {
    ok: true,
    action: actionName,
    sessionId: finalSid || null,
    text: String(text || '').slice(0, 12000),
  };
}

export async function opencodeAction(act = {}, opts = {}) {
  const action = String(act.action || 'status').toLowerCase();
  try {
    if (action === 'status') return await statusAction();
    if (action === 'metadata') return await metadataAction();
    if (action === 'ask') return runTurn(act, 'ask', opts);
    if (action === 'new') return runTurn(act, 'new', opts);
    if (action === 'send') return runTurn(act, 'send', opts);
    return { ok: false, error: `Unsupported opencode action: ${act.action}. Use status|ask|new|send|metadata.` };
  } catch (e) {
    return { ok: false, error: `opencode ${action} failed: ${String(e?.message || e).slice(0, 240)}` };
  }
}
