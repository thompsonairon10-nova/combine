// Nova -> Antigravity tool backend (owner order 2026-12-14, both-ways
// pairing Phase 4). Drives Google's `agy` CLI in print mode from
// Nova-Powers so Sister can use Antigravity as an external agent.
// Safe by default: sandbox on unless explicitly disabled, no
// --dangerously-skip-permissions ever, approval is gated by the
// caller in nova-powers.mjs. The Google sign-in itself is the
// owner's step (`agy login` once in a terminal) — auth failures are
// reported as that exact blocker, never bypassed.
import { spawn } from 'node:child_process';
import { existsSync, readFileSync, writeFileSync, readdirSync, mkdirSync, statSync } from 'node:fs';
import { join, dirname, delimiter } from 'node:path';
import { homedir } from 'node:os';
import { fileURLToPath } from 'node:url';

const HOME = homedir();
const CLI_DIR = dirname(fileURLToPath(import.meta.url));
const REPO = dirname(CLI_DIR);
const AGY_BIN = join(HOME, '.local', 'bin', 'agy');
const BIN = existsSync(AGY_BIN) ? AGY_BIN : 'agy';
const SESSIONS_FILE = join(HOME, '.nova-cli', 'antigravity-sessions.json');
const MCP_CONFIG = join(HOME, '.gemini', 'config', 'mcp_config.json');

function agyCommand(args) {
  // The Nova-Powers MCP daemon runs as root in launchd's system audit
  // session. The owner's Antigravity sign-in lives in their login
  // Keychain, which that session cannot read — agy then reports
  // "Please sign in" even though the Mac terminal is signed in
  // (verified live: daemon status signedInHint=false while terminal
  // and `launchctl asuser` contexts both authenticate). When euid is
  // root, enter the owner's launchd user domain via the supported
  // `launchctl asuser` mechanism so agy inherits the owner's session.
  // No credentials are copied and no macOS protection is disabled;
  // in a normal user terminal nothing changes.
  try {
    if (typeof process.geteuid === 'function' && process.geteuid() === 0 && BIN.startsWith('/')) {
      const ownerUid = statSync(HOME).uid;
      if (Number.isInteger(ownerUid) && ownerUid > 0 && ownerUid !== process.geteuid()) {
        return { cmd: '/bin/launchctl', argv: ['asuser', String(ownerUid), BIN, ...args] };
      }
    }
  } catch {}
  return { cmd: BIN, argv: args };
}

function runAgy(args, timeoutMs = 30000, opts = {}) {
  // Async spawn (fix-all 2026-12-14): sync spawns froze the CLI.
  // opts.signal: adapter-native cancellation (SIGTERM via spawn signal,
  // SIGKILL escalation, acknowledgement via cancelled:true).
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
    const { cmd, argv } = agyCommand(args);
    const child = spawn(cmd, argv, {
      cwd: REPO,
      env: { ...process.env, PATH: [join(HOME, '.local', 'bin'), process.env.PATH || ''].join(delimiter) },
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

const AUTH_FAIL_RE = /sign in|log ?in required|unauthenticated|not logged in|authentication failed|please login|login required/i;
const authFailed = (t) => AUTH_FAIL_RE.test(String(t || ''));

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

function pickString(obj, keys, depth = 0) {
  if (depth > 4 || obj == null) return '';
  if (typeof obj === 'string') return obj;
  if (Array.isArray(obj)) {
    for (const v of obj) { const s = pickString(v, keys, depth + 1); if (s) return s; }
    return '';
  }
  if (typeof obj === 'object') {
    for (const k of keys) {
      const v = obj[k];
      if (typeof v === 'string' && v.trim()) return v;
    }
    for (const v of Object.values(obj)) { const s = pickString(v, keys, depth + 1); if (s) return s; }
  }
  return '';
}

function longestText(v, depth = 0) {
  if (depth > 6 || v == null) return '';
  if (typeof v === 'string') return v;
  if (Array.isArray(v)) {
    let best = '';
    for (const x of v) { const s = longestText(x, depth + 1); if (s.length > best.length) best = s; }
    return best;
  }
  if (typeof v === 'object') {
    let best = '';
    for (const [k, x] of Object.entries(v)) {
      if (/id$/i.test(k)) continue;
      const s = longestText(x, depth + 1);
      if (s.length > best.length) best = s;
    }
    return best;
  }
  return '';
}

function extractTurnOutput(stdout) {
  const raw = String(stdout || '').trim();
  if (!raw) return { text: '', conversationId: '' };
  try {
    const parsed = JSON.parse(raw);
    const topText = ['response', 'text', 'result', 'output', 'content', 'message', 'reply']
      .map((k) => parsed?.[k]).find((v) => typeof v === 'string' && v.trim());
    const longest = longestText(parsed);
    const text = (topText && topText.trim()) || (longest && longest.length >= 40 ? longest : '') || topText || '';
    const conversationId = pickString(parsed, ['conversation_id', 'conversationId', 'session_id', 'sessionId']);
    return { text: text || raw, conversationId };
  } catch {
    return { text: raw, conversationId: '' };
  }
}

async function statusAction() {
  const ver = await runAgy(['--version'], 15000);
  const usage = await runAgy(['usage'], 20000);
  const usageText = `${usage.stdout}\n${usage.stderr}`;
  let mcpServers = [];
  try {
    const cfg = JSON.parse(readFileSync(MCP_CONFIG, 'utf8'));
    mcpServers = Object.keys(cfg?.mcpServers || {});
  } catch {}
  let convCount = -1;
  try { convCount = readdirSync(join(HOME, '.gemini', 'antigravity', 'conversations')).length; } catch {}
  const signedInHint = usage.rc === 0 && !authFailed(usageText) && usageText.trim().length > 20;
  return {
    ok: true,
    action: 'status',
    agy: {
      bin: BIN,
      version: (ver.stdout || ver.stderr || '').trim().split('\n')[0].slice(0, 80),
      installed: existsSync(BIN) || ver.rc === 0,
    },
    antigravityApp: existsSync('/Applications/Antigravity.app'),
    mcpServers,
    bridgeExists: existsSync(join(CLI_DIR, 'nova-mcp-stdio-bridge.mjs')),
    conversationsCount: convCount,
    signedInHint,
    usageFirstLine: usageText.trim().split('\n').filter(Boolean)[0]?.slice(0, 160) || '',
  };
}

async function metadataAction() {
  const r = await runAgy(['conversations', 'list'], 30000);
  let text = (r.stdout || r.stderr || '').trim();
  if (r.rc !== 0 || !text) {
    try {
      const names = readdirSync(join(HOME, '.gemini', 'antigravity', 'conversations')).slice(0, 20);
      text = names.join('\n');
    } catch {}
  }
  return {
    ok: true,
    action: 'metadata',
    conversationsText: text.slice(0, 4000),
    aliases: loadAliases(),
  };
}

async function runTurn(act, actionName, opts = {}) {
  const prompt = String(act.prompt || act.text || act.task || '').trim();
  if (!prompt) return { ok: false, error: `antigravity ${actionName} needs a prompt.` };
  if (prompt.length > 8000) return { ok: false, error: 'Prompt too long (max 8000 chars).' };
  const timeoutMs = Math.max(10000, Math.min(900000, Number(act.timeoutMs || act.timeout || 45000) || 45000));
  const args = ['--print', prompt, '--output-format', 'json', '--print-timeout', `${Math.ceil(timeoutMs / 1000)}s`];
  if (act.sandbox !== false) args.push('--sandbox');
  const mode = String(act.mode || '').toLowerCase();
  if (['plan', 'accept-edits', 'auto'].includes(mode)) args.push('--mode', mode);
  if (act.model) args.push('--model', String(act.model).slice(0, 100));
  const aliases = loadAliases();
  let conversationId = '';
  if (actionName === 'send') {
    const target = String(act.conversation || act.session || act.sessionAlias || '');
    conversationId = aliases[target]?.conversationId || target;
    if (!conversationId) {
      return { ok: false, error: 'send needs conversation/session (or a saved alias from `new`). Known aliases: ' + (Object.keys(aliases).join(', ') || '(none)') };
    }
    args.push('--conversation', conversationId);
  }
  const r = await runAgy(args, timeoutMs + 30000, opts);
  if (r.cancelled) return { ok: false, action: actionName, cancelled: true, error: 'cancelled' };
  const combined = `${r.stdout}\n${r.stderr}`;
  if (authFailed(combined)) {
    return {
      ok: false,
      action: actionName,
      error: 'Antigravity is not signed in. Owner step: run `agy login` once in a Mac terminal and complete Google sign-in, then retry.',
      detail: combined.trim().split('\n').filter(Boolean)[0]?.slice(0, 200) || '',
    };
  }
  const { text, conversationId: outConvId } = extractTurnOutput(r.stdout);
  if (r.rc !== 0 && !text) {
    return { ok: false, action: actionName, error: `agy exited ${r.rc}${r.error ? ' (' + r.error.slice(0, 120) + ')' : ''}: ${(r.stderr || r.stdout || '').trim().split('\n').filter(Boolean)[0]?.slice(0, 240) || 'no output'}` };
  }
  const finalConvId = outConvId || conversationId;
  if (actionName === 'new') {
    const alias = String(act.label || act.session || act.alias || '').trim();
    if (alias) saveAlias(alias, { conversationId: finalConvId || null, createdAt: new Date().toISOString(), label: alias });
  }
  return {
    ok: true,
    action: actionName,
    conversationId: finalConvId || null,
    text: String(text || '').slice(0, 12000),
    sandboxed: act.sandbox !== false,
  };
}

export async function antigravityAction(act = {}, opts = {}) {
  const action = String(act.action || 'status').toLowerCase();
  try {
    if (action === 'status') return await statusAction();
    if (action === 'metadata') return await metadataAction();
    if (action === 'ask') return await runTurn(act, 'ask', opts);
    if (action === 'new') return await runTurn(act, 'new', opts);
    if (action === 'send') return await runTurn(act, 'send', opts);
    return { ok: false, error: `Unsupported antigravity action: ${act.action}. Use status|ask|new|send|metadata.` };
  } catch (e) {
    return { ok: false, error: `antigravity ${action} failed: ${String(e?.message || e).slice(0, 240)}` };
  }
}
