// Nova -> Hermes Agent tool backend (owner order 2026-12-14: "do
// hermes agent the same way" as Antigravity/OpenCode both-ways).
// Drives the local Hermes CLI (`hermes chat --oneshot`) from
// Nova-Powers so Sister can delegate work to a Hermes session.
// Reverse direction: Hermes config registers the nova-powers MCP
// server via cli/nova-mcp-stdio-bridge.mjs (stdio, token read at
// runtime by the bridge, port door 17655) — see ~/.hermes/config.yaml.
// Approval is gated by the caller in nova-powers.mjs. No --yolo
// flag is ever passed; Hermes permission config decides.
import { spawn } from 'node:child_process';
import { existsSync, readFileSync, writeFileSync, mkdirSync, readdirSync } from 'node:fs';
import { join, dirname, delimiter } from 'node:path';
import { homedir } from 'node:os';
import { fileURLToPath } from 'node:url';

const HOME = homedir();
const CLI_DIR = dirname(fileURLToPath(import.meta.url));
const REPO = dirname(CLI_DIR);
const VENV = join(HOME, 'hermes-agent', '.venv');
const BIN_CANDIDATE = join(VENV, 'bin', 'hermes');
const INSTALLER_BIN = join(HOME, '.local', 'bin', 'hermes');
// Installer binary (full deps, ~/.hermes install) wins when its target is
// actually reachable; dev venv is the fallback (owner 2026-12-14: installer
// via Powers). Phase 2: the ~/.local/bin launcher exists but its target
// under root-owned ~/.hermes is inaccessible — existsSync on the launcher
// alone sent every run to a dead path (exit 126), so probe the target too.
const INSTALLER_TARGET = join(HOME, '.hermes', 'hermes-agent', '.hermes', 'bin', 'hermes');
const INSTALLER_OK = existsSync(INSTALLER_BIN) && existsSync(INSTALLER_TARGET);
const BIN = INSTALLER_OK ? INSTALLER_BIN : (existsSync(BIN_CANDIDATE) ? BIN_CANDIDATE : 'hermes');
const SESSIONS_FILE = join(HOME, '.nova-cli', 'hermes-sessions.json');

function runHermes(args, timeoutMs = 30000, opts = {}) {
  // Async spawn (fix-all 2026-12-14): a sync spawn here froze the
  // whole in-process MCP/CLI event loop for the full timeout.
  // opts.signal: adapter-native cancellation — abort kills the child
  // (SIGTERM via spawn signal, SIGKILL escalation) and the result is
  // acknowledged with cancelled:true.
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
      env: { ...process.env, PATH: [join(VENV, 'bin'), join(HOME, '.local', 'bin'), process.env.PATH || ''].join(delimiter) },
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

const stripAnsi = (s) => String(s || '').replace(/\x1b\[[0-9;]*m/g, '');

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

function mcpSdkInstalled() {
  for (const venv of [VENV, join(HOME, '.hermes', 'hermes-agent', '.venv')]) {
    try {
      const lib = join(venv, 'lib');
      for (const py of readdirSync(lib)) {
        try {
          if (readdirSync(join(lib, py, 'site-packages')).some((n) => n === 'mcp' || n.startsWith('mcp-'))) return true;
        } catch {}
      }
    } catch {}
  }
  return false;
}

async function newestSessionId() {
  const r = await runHermes(['sessions', 'list'], 30000);
  const text = stripAnsi(r.stdout || r.stderr || '');
  const m = text.match(/\b[0-9a-f]{8}-[0-9a-f-]{27,}\b|\bses_[A-Za-z0-9]+\b/);
  return m ? m[0] : '';
}

function providerKeyConfigured() {
  try {
    const envText = readFileSync(join(HOME, '.hermes', '.env'), 'utf8');
    return envText.split('\n').some((l) => { const m = l.match(/^\s*(?:export\s+)?OPENROUTER_API_KEY\s*=\s*(.+)$/); return !!m && m[1].trim().length > 0; });
  } catch { return false; }
}

async function statusAction() {
  const ver = await runHermes(['--version'], 20000);
  const versionLine = stripAnsi(ver.stdout || ver.stderr || '').split('\n').find((l) => /Hermes Agent/i.test(l)) || '';
  const st = await runHermes(['status'], 30000);
  const statusText = stripAnsi(st.stdout || st.stderr || '');
  const modelLine = statusText.split('\n').map((l) => l.trim()).find((l) => /^Model:/i.test(l)) || '';
  const ml = await runHermes(['mcp', 'list'], 60000);
  const mcpText = stripAnsi(ml.stdout || ml.stderr || '');
  const providerKey = providerKeyConfigured();
  const modelConfigured = Boolean(modelLine) && !/\(not set\)/i.test(modelLine);
  const installed = existsSync(BIN) || ver.rc === 0;
  // A model name alone is not 'configured': turns still fail
  // without a provider key reachable by the child (its .env has
  // none today; the key may arrive via the parent environment).
  const configured = modelConfigured && (providerKey || Boolean(process.env.OPENROUTER_API_KEY));
  return {
    ok: installed && configured,
    action: 'status',
    blocker: !installed
      ? 'Hermes binary not found (installer and venv paths checked).'
      : (!configured ? 'Hermes has no provider configured: add OPENROUTER_API_KEY to ~/.hermes/.env yourself (never in chat) or run `hermes setup` in a terminal.' : ''),
    hermes: {
      bin: BIN,
      version: versionLine.slice(0, 120),
      installed,
    },
    modelConfigured,
    providerKeyConfigured: providerKey,
    configured,
    modelLine: modelLine.slice(0, 120),
    novaPowersMcpRegistered: /nova-powers/.test(mcpText),
    mcpSdkInstalled: mcpSdkInstalled(),
  };
}

async function metadataAction() {
  const r = await runHermes(['sessions', 'list'], 30000);
  const text = stripAnsi(r.stdout || r.stderr || '').trim();
  return { ok: true, action: 'metadata', sessionsText: text.slice(0, 4000), aliases: loadAliases() };
}

async function runTurn(act, actionName, opts = {}) {
  const prompt = String(act.prompt || act.text || act.task || '').trim();
  if (!prompt) return { ok: false, error: `hermes ${actionName} needs a prompt.` };
  if (prompt.length > 8000) return { ok: false, error: 'Prompt too long (max 8000 chars).' };
  const timeoutMs = Math.max(10000, Math.min(900000, Number(act.timeoutMs || act.timeout || 45000) || 45000));
  const args = ['chat', '-q', prompt, '--oneshot'];
  if (act.model) args.push('-m', String(act.model).slice(0, 120));
  const aliases = loadAliases();
  let sessionId = '';
  if (actionName === 'send') {
    const target = String(act.session || act.conversation || act.sessionAlias || '');
    sessionId = aliases[target]?.sessionId || target;
    if (!sessionId) {
      return { ok: false, error: 'send needs session (or a saved alias from `new`). Known aliases: ' + (Object.keys(aliases).join(', ') || '(none)') };
    }
    args.push('--resume', sessionId);
  }
  const r = await runHermes(args, timeoutMs + 30000, opts);
  if (r.cancelled) return { ok: false, action: actionName, cancelled: true, error: 'cancelled' };
  const text = stripAnsi(r.stdout || '').trim();
  if (/isn't configured|No interactive TTY|Run:  hermes setup|couldn't start the model connection|Gateway connection failed|no API keys|not configured yet/i.test(text)) {
    return { ok: false, action: actionName, error: 'Hermes is not configured yet (no provider API key). Owner step: add OPENROUTER_API_KEY to ~/.hermes/.env yourself (never in chat) or run `hermes setup` in a terminal, then retry.', detail: text.slice(0, 300) };
  }
  if (r.rc !== 0 && !text) {
    return { ok: false, action: actionName, error: `hermes chat exited ${r.rc}${r.error ? ' (' + r.error.slice(0, 120) + ')' : ''}: ${(r.stderr || '').trim().split('\n').filter(Boolean)[0]?.slice(0, 240) || 'no output'}` };
  }
  let finalSid = sessionId;
  if (actionName === 'new') {
    finalSid = (await newestSessionId()) || sessionId;
    const alias = String(act.label || act.session || act.alias || '').trim();
    if (alias && finalSid) saveAlias(alias, { sessionId: finalSid, createdAt: new Date().toISOString(), label: alias });
  }
  return { ok: true, action: actionName, sessionId: finalSid || null, text: text.slice(0, 12000) };
}

export async function hermesAction(act = {}, opts = {}) {
  const action = String(act.action || 'status').toLowerCase();
  try {
    if (action === 'status') return await statusAction();
    if (action === 'metadata') return await metadataAction();
    if (action === 'ask') return await runTurn(act, 'ask', opts);
    if (action === 'new') return await runTurn(act, 'new', opts);
    if (action === 'send') return await runTurn(act, 'send', opts);
    return { ok: false, error: `Unsupported hermes action: ${act.action}. Use status|ask|new|send|metadata.` };
  } catch (e) {
    return { ok: false, error: `hermes ${action} failed: ${String(e?.message || e).slice(0, 240)}` };
  }
}
