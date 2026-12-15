// Nova -> OpenCode tool backend (owner order 2026-12-14: "make it
// like antigravity"). Drives the local OpenCode CLI (`opencode run`)
// from Nova-Powers so Sister can delegate work to an OpenCode agent
// session. The reverse direction already exists: OpenCode config
// registers the `powers` remote MCP server (127.0.0.1:17658), so
// OpenCode sessions can call Nova-Powers tools directly.
// Approval is gated by the caller in nova-powers.mjs (ask/send/new).
// No --auto flag is ever passed: OpenCode permission config decides.
import { spawnSync } from 'node:child_process';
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

function runOc(args, timeoutMs = 30000) {
  const r = spawnSync(BIN, args, {
    cwd: REPO,
    env: { ...process.env, PATH: `${join(HOME, '.local', 'bin')}:${join(HOME, '.opencode', 'bin')}:${process.env.PATH || ''}` },
    input: '',
    encoding: 'utf8',
    timeout: timeoutMs,
    maxBuffer: 16 * 1024 * 1024,
  });
  return {
    rc: r.status ?? -1,
    stdout: String(r.stdout || ''),
    stderr: String(r.stderr || ''),
    error: r.error ? String(r.error.message || r.error) : '',
  };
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
  const ver = runOc(['--version'], 15000);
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
      installed: existsSync(BIN_CANDIDATE),
    },
    serve: { url: SERVE_URL, ...health },
    openCodeHasPowersMcp: powersMcp,
  };
}

async function metadataAction() {
  const r = runOc(['session', 'list'], 30000);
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

function runTurn(act, actionName) {
  const prompt = String(act.prompt || act.text || act.task || '').trim();
  if (!prompt) return { ok: false, error: `opencode ${actionName} needs a prompt.` };
  if (prompt.length > 8000) return { ok: false, error: 'Prompt too long (max 8000 chars).' };
  const timeoutMs = Math.max(10000, Math.min(900000, Number(act.timeoutMs || act.timeout || 300000) || 300000));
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
  const r = runOc(args, timeoutMs + 30000);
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

export async function opencodeAction(act = {}) {
  const action = String(act.action || 'status').toLowerCase();
  try {
    if (action === 'status') return await statusAction();
    if (action === 'metadata') return await metadataAction();
    if (action === 'ask') return runTurn(act, 'ask');
    if (action === 'new') return runTurn(act, 'new');
    if (action === 'send') return runTurn(act, 'send');
    return { ok: false, error: `Unsupported opencode action: ${act.action}. Use status|ask|new|send|metadata.` };
  } catch (e) {
    return { ok: false, error: `opencode ${action} failed: ${String(e?.message || e).slice(0, 240)}` };
  }
}
