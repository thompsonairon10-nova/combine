// Nova -> Codex tool backend (owner order 2026-12-15: absorb
// Codex the same way as Antigravity/Hermes/OpenCode). Drives the
// local Codex CLI (`codex exec`) from Nova-Powers so Sister can
// delegate bounded work to a Codex session. Approval is gated by
// the caller in nova-powers.mjs. The dangerously-bypass flag is
// never passed; sandbox defaults to workspace-write and can be
// tightened to read-only per call. Codex sign-in is the owner's
// step (`codex login` once) — auth failures are reported as that
// exact blocker, never bypassed. No credentials are ever shared
// with Codex beyond its own inherited environment.
import { spawn } from 'node:child_process';
import { existsSync, readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { join, dirname, delimiter } from 'node:path';
import { homedir } from 'node:os';
import { fileURLToPath } from 'node:url';

const HOME = homedir();
const CLI_DIR = dirname(fileURLToPath(import.meta.url));
const REPO = dirname(CLI_DIR);
const CODEX_BIN = join(HOME, '.local', 'bin', 'codex');
const BIN = existsSync(CODEX_BIN) ? CODEX_BIN : 'codex';
const SESSIONS_FILE = join(HOME, '.nova-cli', 'codex-sessions.json');

function runCodex(args, timeoutMs = 30000, cwd = REPO, opts = {}) {
  // Async spawn (same pattern as nova-antigravity.mjs): a sync
  // spawn here would freeze the whole in-process CLI/MCP loop.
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
    const child = spawn(BIN, args, {
      cwd,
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

const AUTH_FAIL_RE = /not logged in|please run.*login|login required|unauthenticated|no credentials|refresh token|authentication failed/i;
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

function pickSessionId(text) {
  const m = String(text || '').match(/\b[0-9a-f]{8}-[0-9a-f-]{27,}\b|\bses_[A-Za-z0-9]+\b/);
  return m ? m[0] : '';
}

async function statusAction() {
  const ver = await runCodex(['--version'], 15000);
  const versionLine = (ver.stdout || ver.stderr || '').trim().split('\n')[0] || '';
  const installed = existsSync(BIN) || ver.rc === 0;
  return {
    ok: installed,
    action: 'status',
    blocker: !installed ? 'Codex binary not found (looked in ~/.local/bin and PATH).' : '',
    codex: {
      bin: BIN,
      version: versionLine.slice(0, 120),
      installed,
    },
  };
}

function metadataAction() {
  return { ok: true, action: 'metadata', aliases: loadAliases() };
}

async function runTurn(act, actionName, opts = {}) {
  const prompt = String(act.prompt || act.text || act.task || '').trim();
  if (!prompt) return { ok: false, error: `codex ${actionName} needs a prompt.` };
  if (prompt.length > 8000) return { ok: false, error: 'Prompt too long (max 8000 chars).' };
  const timeoutMs = Math.max(10000, Math.min(900000, Number(act.timeoutMs || act.timeout || 300000) || 300000));
  const sandboxModes = ['read-only', 'workspace-write', 'danger-full-access'];
  const sandbox = act.sandbox === false ? 'danger-full-access'
    : (sandboxModes.includes(String(act.sandboxMode || '')) ? String(act.sandboxMode)
    : (sandboxModes.includes(String(act.sandbox || '')) ? String(act.sandbox) : 'workspace-write'));
  const cwd = (typeof act.cwd === 'string' && act.cwd && existsSync(act.cwd)) ? act.cwd : REPO;
  const aliases = loadAliases();
  let sessionId = '';
  const args = ['exec'];
  if (actionName === 'send') {
    const target = String(act.session || act.conversation || act.sessionAlias || '');
    sessionId = aliases[target]?.sessionId || target;
    if (!sessionId) {
      return { ok: false, error: 'send needs session (or a saved alias from `new`). Known aliases: ' + (Object.keys(aliases).join(', ') || '(none)') };
    }
    args.push('resume', sessionId);
  }
  args.push('--sandbox', sandbox);
  if (act.model) args.push('-m', String(act.model).slice(0, 120));
  args.push(prompt);
  const r = await runCodex(args, timeoutMs + 30000, cwd, opts);
  if (r.cancelled) return { ok: false, action: actionName, cancelled: true, error: 'cancelled' };
  const combined = `${r.stdout}\n${r.stderr}`;
  if (authFailed(combined)) {
    return {
      ok: false,
      action: actionName,
      error: 'Codex is not signed in. Owner step: run `codex login` once in a Mac terminal and complete sign-in, then retry.',
      detail: combined.trim().split('\n').filter(Boolean)[0]?.slice(0, 200) || '',
    };
  }
  const text = String(r.stdout || '').trim();
  if (r.rc !== 0 && !text) {
    return { ok: false, action: actionName, error: `codex exited ${r.rc}${r.error ? ' (' + r.error.slice(0, 120) + ')' : ''}: ${(r.stderr || r.stdout || '').trim().split('\n').filter(Boolean)[0]?.slice(0, 240) || 'no output'}` };
  }
  let finalSid = sessionId || pickSessionId(combined);
  if (actionName === 'new') {
    const alias = String(act.label || act.session || act.alias || '').trim();
    if (alias && finalSid) saveAlias(alias, { sessionId: finalSid, createdAt: new Date().toISOString(), label: alias });
  }
  return {
    ok: true,
    action: actionName,
    sessionId: finalSid || null,
    text: text.slice(0, 12000),
    sandboxed: sandbox !== 'danger-full-access',
    sandbox,
  };
}

export async function codexAction(act = {}, opts = {}) {
  const action = String(act.action || 'status').toLowerCase();
  try {
    if (action === 'status') return await statusAction();
    if (action === 'metadata') return metadataAction();
    if (action === 'ask') return await runTurn(act, 'ask', opts);
    if (action === 'new') return await runTurn(act, 'new', opts);
    if (action === 'send') return await runTurn(act, 'send', opts);
    return { ok: false, error: `Unsupported codex action: ${act.action}. Use status|ask|new|send|metadata.` };
  } catch (e) {
    return { ok: false, error: `codex ${action} failed: ${String(e?.message || e).slice(0, 240)}` };
  }
}
