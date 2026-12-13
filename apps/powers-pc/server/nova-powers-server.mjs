#!/usr/bin/env node
// Nova Powers PC server — wiring of record (Harlem, 2026-12-10).
//
// Step 2: serves nova-powers.html exact layout on :17660.
// Steps 3-8 add, one by one: chat session API (real brain/tools,
// honest offline, preview clearly labeled), SSE step events,
// real settings, term-sync :17656 (LAN/Tailscale only, public
// funnel preview-only token disabled), pairing NOVA1 + brain sync.
//
// No fake runtime: a surface that cannot answer real says so.
import http from 'node:http';
import { existsSync, readFileSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { homedir } from 'node:os';

const HERE = dirname(fileURLToPath(import.meta.url));
const HTML_PATH = process.env.NOVA_POWERS_HTML
  || join(HERE, '..', '..', 'phone-android', 'assets', 'nova-powers.html');
const PORT = Number(process.env.NOVA_POWERS_PORT || 17660);
export const LINK_HOME = process.env.NOVA_LINK_HOME || join(homedir(), '.nova-cli');

export function isPrivateAddress(ip) {
  if (!ip) return false;
  const a = String(ip).replace(/^::ffff:/, '');
  if (a === '::1' || a === '127.0.0.1' || a.startsWith('127.')) return true;
  if (a.startsWith('10.') || a.startsWith('192.168.')) return true;
  const m = a.match(/^172\.(\d+)\./);
  if (m && Number(m[1]) >= 16 && Number(m[1]) <= 31) return true;
  // Tailscale CGNAT 100.64.0.0/10
  const t = a.match(/^100\.(\d+)\./);
  if (t && Number(t[1]) >= 64 && Number(t[1]) <= 127) return true;
  if (a.startsWith('fd7a:') || a.startsWith('fe80:')) return true;
  return false;
}

// Public-funnel visitors arrive via a proxy/funnel header or a
// non-private peer. Preview-only rules key off this.
export function isPublicRequest(req) {
  if (req.headers['x-forwarded-for'] || req.headers['tailscale-funnel-request']) return true;
  return !isPrivateAddress(req.socket?.remoteAddress);
}

export function sendJson(res, status, body) {
  res.writeHead(status, {
    'content-type': 'application/json; charset=utf-8',
    'cache-control': 'no-store',
    'access-control-allow-origin': '*',
    'access-control-allow-headers': 'content-type,x-nova-term-token,x-nova-pair',
    'access-control-allow-methods': 'GET,POST,PUT,OPTIONS',
  });
  res.end(JSON.stringify(body));
}

export async function readJson(req, cap = 262144) {
  let raw = '';
  for await (const part of req) {
    raw += part;
    if (raw.length > cap) throw new Error('body too long');
  }
  if (!raw.trim()) return {};
  return JSON.parse(raw);
}

// Route table filled one wiring step at a time.
export const routes = [];

export function createPowersServer() {
  return http.createServer(async (req, res) => {
    const url = new URL(req.url || '/', 'http://127.0.0.1');
    if (req.method === 'OPTIONS') return sendJson(res, 200, { ok: true });
    // Step 2: exact layout at / and /nova-powers.html
    if (req.method === 'GET' && (url.pathname === '/' || url.pathname === '/nova-powers.html')) {
      if (!existsSync(HTML_PATH)) return sendJson(res, 500, { error: 'nova-powers.html missing on PC' });
      const html = readFileSync(HTML_PATH);
      res.writeHead(200, { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-store' });
      return res.end(html);
    }
    if (req.method === 'GET' && url.pathname === '/api/health') {
      return sendJson(res, 200, { ok: true, service: 'nova-powers', port: PORT, preview: isPublicRequest(req) });
    }
    // Interactive previews (owner law 2026-12-13: BOTH ways — a
    // PC link and a phone link, because the computer URL does
    // not open in the phone browser): serve ~/Desktop preview
    // HTMLs read-only on this port (tailnet-reachable).
    if (req.method === 'GET' && url.pathname.startsWith('/preview/')) {
      const name = decodeURIComponent(url.pathname.slice('/preview/'.length));
      if (!name || name.includes('/') || name.includes('..')) return sendJson(res, 400, { error: 'Bad preview name.' });
      const file = join(homedir(), 'Desktop', name);
      if (!existsSync(file)) return sendJson(res, 404, { error: 'Preview not found.' });
      const ctype = name.endsWith('.png') ? 'image/png' : name.endsWith('.jpg') || name.endsWith('.jpeg') ? 'image/jpeg' : name.endsWith('.html') ? 'text/html; charset=utf-8' : 'application/octet-stream';
      res.writeHead(200, { 'content-type': ctype, 'cache-control': 'no-store' });
      return res.end(readFileSync(file));
    }
    for (const r of routes) {
      if (r.method === req.method && r.path === url.pathname) {
        try { return await r.handler(req, res, url); }
        catch (e) { return sendJson(res, 500, { error: String(e?.message || e) }); }
      }
    }
    return sendJson(res, 404, { error: 'Unknown endpoint.' });
  });
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const server = createPowersServer();
  server.listen(PORT, '0.0.0.0', () => {
    console.log(`Nova Powers web UI http://0.0.0.0:${PORT}/ (exact layout: ${HTML_PATH})`);
  });
  startTermSync()
    .then(({ port }) => console.log(`Nova term-sync http://0.0.0.0:${port}/term (token ~/.nova-cli/term-token.txt)`))
    .catch((e) => console.error('term-sync failed:', e.message));
}

// ---------- Step 3: chat session, real brain/tools ----------
// Step 4 event bus lives here too (verified as its own step).
import { mkdirSync, writeFileSync, readdirSync, statSync } from 'node:fs';
import { execFile } from 'node:child_process';
import { randomBytes } from 'node:crypto';

export const eventClients = new Set(); // {res, sessionId}
// 167: one steps stream both screens — every step stamped
// id/seq/origin, broadcast to all, ring replay on reconnect.
let stepSeq = 0; const stepRing = [];
export function emitStep(sessionId, ev) {
  const full = { id: ev.id || ('pc-' + (++stepSeq)), seq: stepSeq,
    origin: ev.origin || 'pc', ts: Date.now(), sessionId, ...ev };
  if (!ev.id) full.seq = stepSeq; else full.seq = ++stepSeq;
  stepRing.push(full); if (stepRing.length > 100) stepRing.shift();
  const data = `id: ${full.seq}\nevent: task\ndata: ${JSON.stringify(full)}\n\n`;
  for (const c of eventClients) { try { c.res.write(data); } catch {} }
}

export function loadConfig() {
  const p = join(LINK_HOME, 'config.json');
  try { return JSON.parse(readFileSync(p, 'utf8')); } catch { return {}; }
}
export function saveConfig(cfg) {
  mkdirSync(LINK_HOME, { recursive: true });
  writeFileSync(join(LINK_HOME, 'config.json'), JSON.stringify(cfg, null, 2) + '\n', { mode: 0o600 });
}
export function brainKey(cfg) {
  return process.env.OPENROUTER_API_KEY || process.env.NOVA_OPENROUTER_KEY
    || cfg.OpenRouterKey || cfg.openRouterKey || cfg.OPENROUTER_API_KEY || '';
}
export function brainModel(cfg) {
  return process.env.NOVA_MODEL || cfg.ModelOR || cfg.model || 'openrouter/auto';
}

const sessions = new Map();
function newSession() {
  const id = randomBytes(12).toString('hex');
  sessions.set(id, { id, history: [], createdAt: Date.now() });
  return sessions.get(id);
}

const TOOLS = [
  { type: 'function', function: { name: 'list_dir', description: 'List a directory on the PC', parameters: { type: 'object', properties: { path: { type: 'string' } }, required: ['path'] } } },
  { type: 'function', function: { name: 'read_file', description: 'Read a text file on the PC (capped)', parameters: { type: 'object', properties: { path: { type: 'string' } }, required: ['path'] } } },
  { type: 'function', function: { name: 'run_command', description: 'Run a shell command on the PC', parameters: { type: 'object', properties: { command: { type: 'string' } }, required: ['command'] } } },
];
function runTool(name, args) {
  return new Promise((resolve) => {
    try {
      if (name === 'list_dir') {
        const p = String(args.path || homedir());
        resolve(readdirSync(p).slice(0, 200).join('\n') || '(empty)');
      } else if (name === 'read_file') {
        const p = String(args.path || '');
        if (statSync(p).size > 262144) return resolve('file too large to read whole');
        resolve(readFileSync(p, 'utf8').slice(0, 20000));
      } else if (name === 'run_command') {
        execFile('/bin/bash', ['-lc', String(args.command || '')],
          { timeout: 60000, maxBuffer: 1048576, cwd: homedir() },
          (e, stdout, stderr) => resolve(((stdout || '') + (stderr || '')).slice(0, 20000)
            || (e ? `exit: ${e.message}` : '(no output)')));
      } else resolve(`unknown tool ${name}`);
    } catch (e) { resolve(`tool error: ${e.message}`); }
  });
}

async function realChat(session, text, { toolsAllowed }) {
  const cfg = loadConfig();
  const key = brainKey(cfg);
  if (!key) {
    const err = new Error('Powers brain offline — no OpenRouter key on the PC (set OPENROUTER_API_KEY or ~/.nova-cli/config.json). Nothing faked.');
    err.status = 503; throw err;
  }
  const model = brainModel(cfg);
  session.history.push({ role: 'user', content: text });
  const messages = [
    { role: 'system', content: 'You are Nova, Harlem\'s personal AI, running as Nova Powers on his PC. Plain parts, real work, never fake runtime.' },
    ...session.history.slice(-40),
  ];
  emitStep(session.id, { category: 'thinking', message: 'Thinking through Harlem\'s word', detail: `Real Powers brain (${model}) on the PC.` });
  for (let round = 0; round < 8; round++) {
    const r = await fetch('https://openrouter.ai/api/v1/chat/completions', {
      method: 'POST',
      headers: { authorization: `Bearer ${key}`, 'content-type': 'application/json' },
      body: JSON.stringify({ model, messages, ...(toolsAllowed ? { tools: TOOLS } : {}) }),
    });
    const d = await r.json().catch(() => ({}));
    if (!r.ok) {
      const err = new Error(`Powers brain unreachable — OpenRouter ${r.status}: ${d?.error?.message || 'no detail'}. Nothing faked.`);
      err.status = 503; throw err;
    }
    const msg = d.choices?.[0]?.message || {};
    const calls = msg.tool_calls || [];
    if (!calls.length) {
      const answer = String(msg.content || '').trim();
      if (!answer) { const e = new Error('Powers brain returned an empty reply.'); e.status = 503; throw e; }
      session.history.push({ role: 'assistant', content: answer });
      emitStep(session.id, { category: 'verifying', message: 'Reply standing', detail: 'Real Powers brain reply over /api/chat.' });
      return answer;
    }
    messages.push(msg);
    for (const call of calls) {
      const name = call.function?.name || 'tool';
      let args = {}; try { args = JSON.parse(call.function?.arguments || '{}'); } catch {}
      emitStep(session.id, { category: 'terminal', tool: name, status: 'started', message: `Running ${name}`, detail: JSON.stringify(args).slice(0, 300) });
      const out = await runTool(name, args);
      emitStep(session.id, { category: 'terminal', tool: name, status: 'done', message: `Tool returned: ${name}`, detail: String(out).slice(0, 500) });
      messages.push({ role: 'tool', tool_call_id: call.id, content: String(out) });
    }
  }
  const e = new Error('Powers brain hit the tool round limit without a final reply.'); e.status = 503; throw e;
}

routes.push(
  { method: 'POST', path: '/api/session', handler: async (req, res) => {
      const s = newSession(); return sendJson(res, 200, { id: s.id }); } },
  { method: 'POST', path: '/api/session/resume', handler: async (req, res) => {
      const body = await readJson(req);
      const s = sessions.get(String(body.sessionId || ''));
      if (!s) return sendJson(res, 404, { error: 'session not found' });
      return sendJson(res, 200, { id: s.id }); } },
  { method: 'POST', path: '/api/chat', handler: async (req, res, url) => {
      const body = await readJson(req);
      const text = String(body.text || '').trim();
      if (!text) return sendJson(res, 400, { error: 'empty text' });
      const session = sessions.get(String(body.sessionId || '')) || newSession();
      const preview = isPublicRequest(req) || url.searchParams.get('preview') === '1';
      if (preview) {
        // Public funnel: preview-only, clearly labeled, no
        // brain, no tools, never claiming real runtime.
        emitStep(session.id, { category: 'thinking', message: 'Preview only', detail: 'Public funnel preview — no brain, no tools.' });
        return sendJson(res, 200, {
          sessionId: session.id, preview: true,
          answer: '[Preview only — public funnel] This is the Nova Powers face in preview. Real chat, tools and terminal run paired on Harlem\'s PC/LAN — nothing here is live runtime.',
        });
      }
      try {
        const answer = await realChat(session, text, { toolsAllowed: true });
        return sendJson(res, 200, { sessionId: session.id, answer });
      } catch (e) {
        emitStep(session.id, { category: 'failing', message: 'Chat road offline', detail: String(e.message || e) });
        return sendJson(res, e.status || 503, { error: String(e.message || e), offline: true });
      }
  } },
);

// ---------- Step 4: SSE step stream, phone/PC same stream ----------
routes.push(
  { method: 'GET', path: '/api/events', handler: async (req, res, url) => {
      const sessionId = url.searchParams.get('sessionId') || '';
      res.writeHead(200, {
        'content-type': 'text/event-stream', 'cache-control': 'no-store',
        connection: 'keep-alive', 'access-control-allow-origin': '*',
      });
      res.write(': nova-powers events\n\n');
      const client = { res, sessionId };
      eventClients.add(client);
      const since = Number(req.headers['last-event-id'] || url.searchParams.get('since') || 0);
      for (const ev of stepRing) if (ev.seq > since) {
        try { res.write(`id: ${ev.seq}\nevent: task\ndata: ${JSON.stringify(ev)}\n\n`); } catch {}
      }
      const ping = setInterval(() => { try { res.write(': ping\n\n'); } catch {} }, 25000);
      req.on('close', () => { clearInterval(ping); eventClients.delete(client); });
  } },
);

// ---------- Step 5: settings real values ----------
function mcpServers() {
  for (const p of [join(LINK_HOME, 'mcp.json'), join(homedir(), '.nova-powers', 'mcp.json')]) {
    try {
      const d = JSON.parse(readFileSync(p, 'utf8'));
      const src = d.servers || d.mcpServers || d;
      return Object.entries(src).map(([name, v]) => ({
        name, command: v?.command || '', tools: v?.tools || undefined,
      }));
    } catch {}
  }
  return null; // no file = unavailable, not faked
}
routes.push(
  { method: 'GET', path: '/api/models', handler: async (req, res) => {
      const cfg = loadConfig();
      const current = brainModel(cfg);
      const list = Array.isArray(cfg.Models) && cfg.Models.length ? cfg.Models : [current];
      return sendJson(res, 200, { models: list, current }); } },
  { method: 'POST', path: '/api/model', handler: async (req, res) => {
      if (isPublicRequest(req)) return sendJson(res, 403, { error: 'preview-only: model change is paired/LAN only' });
      const body = await readJson(req);
      const model = String(body.model || '').trim();
      if (!model) return sendJson(res, 400, { error: 'empty model' });
      const cfg = loadConfig();
      cfg.ModelOR = model;
      if (body.level) cfg.ModelLevel = String(body.level);
      saveConfig(cfg);
      emitStep('', { category: 'verifying', message: 'Model synced', detail: `config.json ModelOR = ${model} (picker + Settings + NovaPhone one value via brain sync).` });
      return sendJson(res, 200, { ok: true, current: model }); } },
  { method: 'GET', path: '/api/settings', handler: async (req, res) => {
      const cfg = loadConfig();
      return sendJson(res, 200, {
        model: brainModel(cfg),
        progressUpdates: cfg.ProgressUpdates || '06:30-21:30',
        voice: cfg.Voice || 'phone-side until brain sync',
        keys: 'Harlem signs',
        connections: mcpServers() ? 'mcp file read' : 'no MCP file on PC',
      }); } },
  { method: 'GET', path: '/api/mcp', handler: async (req, res) => {
      const servers = mcpServers();
      if (!servers) return sendJson(res, 404, { error: 'no MCP file on PC — unavailable, not faked' });
      return sendJson(res, 200, { servers }); } },
  { method: 'GET', path: '/api/automation', handler: async (req, res) => {
      try {
        const d = JSON.parse(readFileSync(join(LINK_HOME, 'automation.json'), 'utf8'));
        return sendJson(res, 200, { items: d.items || d.automation || [] });
      } catch { return sendJson(res, 404, { error: 'no automation state file on PC — unavailable, not faked' }); } } },
);

// ---------- Step 6: term-sync :17656, one PC session both ways ----------
import { startNovaTermSync } from '../terminal-sync/nova-term-sync.mjs';

export const termBuffer = [];
let termTotal = 0;
export function termPush(text) {
  for (const line of String(text).split('\n')) {
    termBuffer.push(line); termTotal++;
    if (termBuffer.length > 600) termBuffer.shift();
  }
}
let mirrorCache = { mtimeMs: 0, size: 0, lines: [] };
export function termLinesSince(since) {
  // Mirror wiring (owner 2026-12-13): the phone panel mirrors
  // the Mac Powers terminal itself — serve the tail of the
  // session's own output feed (terminal-mirror.log, written by
  // every Powers process). since=0 -> last 200 lines.
  try {
    const p = join(LINK_HOME, 'terminal-mirror.log');
    const st = statSync(p);
    if (st.mtimeMs !== mirrorCache.mtimeMs || st.size !== mirrorCache.size) {
      mirrorCache = { mtimeMs: st.mtimeMs, size: st.size, lines: readFileSync(p, 'utf8').split('\n') };
    }
  } catch { return { total: 0, lines: [] }; }
  const all = mirrorCache.lines;
  const total = all.length;
  if (since > 0 && since >= total) return { total, lines: [] };
  const from = since === 0 ? Math.max(0, total - 200) : since;
  return { total, lines: all.slice(from) };
}
let termCwd = homedir();
export async function runTermLine(line) {
  // Mirror wiring (owner 2026-12-13): a line typed on the phone
  // enters the SAME Sister session the Mac Powers terminal
  // drives, via the phone-intake worker. Her answer prints in
  // the Mac terminal, lands in terminal-mirror.log, and
  // termLinesSince serves it straight back to the panel.
  const id = 'phone-' + randomBytes(6).toString('hex');
  mkdirSync(join(LINK_HOME, 'stream-intake'), { recursive: true });
  writeFileSync(join(LINK_HOME, 'stream-intake', id + '.json'), JSON.stringify({ id, road: 'tunnel', text: line }));
  termPush(`❯ ${line}`);
}
export async function startTermSync() {
  return startNovaTermSync({ runLine: runTermLine, termLinesSince });
}
routes.push(
  { method: 'GET', path: '/api/term-token', handler: async (req, res) => {
      // Public funnel preview-only: token disabled there.
      if (isPublicRequest(req)) {
        return sendJson(res, 403, { error: 'preview-only: terminal token disabled on public funnel — LAN/Tailscale only' });
      }
      try {
        const token = readFileSync(join(LINK_HOME, 'term-token.txt'), 'utf8').trim();
        if (!token) throw new Error('empty');
        return sendJson(res, 200, { token });
      } catch { return sendJson(res, 503, { error: 'term-sync not started on PC yet' }); } } },
);

// ---------- Step 8: pairing NOVA1 + brain sync ----------
// 167 (owner): baked pair code, same constant as the phone
// source, so she links up automatically on launch when the
// auto-link toggle stands on. LAN/Tailscale only, as before.
const BAKED_PAIR_CODE = 'NOVA1-REDACTED-SEE-HARLEM';
function ensurePairing() {
  mkdirSync(LINK_HOME, { recursive: true });
  const p = join(LINK_HOME, 'pairing.json');
  try {
    const d = JSON.parse(readFileSync(p, 'utf8'));
    if (d.code) return d;
  } catch {}
  const code = 'NOVA1-' + randomBytes(4).toString('hex').toUpperCase();
  const d = { code, createdAt: new Date().toISOString() };
  writeFileSync(p, JSON.stringify(d, null, 2) + '\n', { mode: 0o600 });
  try {
    const desk = join(homedir(), 'Desktop');
    if (existsSync(desk)) writeFileSync(join(desk, 'NOVA-PAIR-CODE.txt'), code + '\n');
  } catch {}
  return d;
}
const BRAIN_FILES = new Set(['shared-memory.json', 'memory.json']);
function brainAuthed(req) {
  if (isPublicRequest(req)) return false;
  const pair = ensurePairing().code;
  return req.headers['x-nova-pair'] === pair || req.headers['x-nova-pair'] === BAKED_PAIR_CODE
    || req.headers['x-nova-term-token'] === ensureTermToken();
}
routes.push(
  { method: 'POST', path: '/api/pair', handler: async (req, res) => {
      if (isPublicRequest(req)) return sendJson(res, 403, { error: 'preview-only: pairing is LAN/Tailscale only' });
      const body = await readJson(req);
      const code = String(body.code || '').trim(); // pair codes are case-sensitive (base64 payload)
      if (!code || (code !== ensurePairing().code && code !== BAKED_PAIR_CODE)) return sendJson(res, 403, { error: 'pair code refused' });
      emitStep('', { category: 'verifying', message: 'Phone paired', detail: 'NOVA1 pair accepted; term token handed over LAN. One session, one brain.' });
      return sendJson(res, 200, { ok: true, termToken: ensureTermToken() }); } },
);
// Brain sync: ~/.nova-cli <-> /sdcard/Nova/brain (phone leg via
// NovaPhoneTerm bridge brainRead/brainWrite). Last write wins,
// updatedAt stamped, nothing merged silently beyond that.
for (const name of BRAIN_FILES) {
  routes.push(
    { method: 'GET', path: `/api/brain/${name}`, handler: async (req, res) => {
        if (!brainAuthed(req)) return sendJson(res, 403, { error: 'brain sync needs pairing (LAN only)' });
        try {
          const raw = readFileSync(join(LINK_HOME, name), 'utf8');
          return sendJson(res, 200, { name, content: JSON.parse(raw) });
        } catch { return sendJson(res, 404, { error: `${name} not on PC yet` }); } } },
    { method: 'PUT', path: `/api/brain/${name}`, handler: async (req, res) => {
        if (!brainAuthed(req)) return sendJson(res, 403, { error: 'brain sync needs pairing (LAN only)' });
        const body = await readJson(req, 4194304);
        if (!body || typeof body.content !== 'object') return sendJson(res, 400, { error: 'content object required' });
        mkdirSync(LINK_HOME, { recursive: true });
        writeFileSync(join(LINK_HOME, name), JSON.stringify(body.content, null, 2) + '\n', { mode: 0o600 });
        emitStep('', { category: 'verifying', message: 'Brain synced', detail: `${name} written to ~/.nova-cli from phone.` });
        return sendJson(res, 200, { ok: true, name }); } },
  );
}
// Phone steps -> rebroadcast to every screen's right panel.
routes.push(
  { method: 'POST', path: '/api/phone-steps', handler: async (req, res) => {
      if (isPublicRequest(req)) return sendJson(res, 403, { error: 'preview-only: phone steps are LAN/Tailscale only' });
      if (req.headers['x-nova-term-token'] !== ensureTermToken()
          && req.headers['x-nova-pair'] !== BAKED_PAIR_CODE
          && req.headers['x-nova-pair'] !== ensurePairing().code)
        return sendJson(res, 403, { error: 'phone steps need pairing (LAN only)' });
      const body = await readJson(req);
      const text = String(body.text || body.message || '').trim();
      if (!text) return sendJson(res, 400, { error: 'text required' });
      const ev = { text, kind: String(body.kind || 'thinking'), detail: String(body.detail || ''), ts: Date.now() };
      const data = `event: phone-step\ndata: ${JSON.stringify(ev)}\n\n`;
      for (const c of eventClients) { try { c.res.write(data); } catch {} }
      emitStep('', { origin: 'phone', category: ev.kind, message: text, detail: ev.detail });
      return sendJson(res, 200, { ok: true }); } },
);
ensurePairing();
export function ensureTermToken() {
  mkdirSync(LINK_HOME, { recursive: true });
  const p = join(LINK_HOME, 'term-token.txt');
  try { const t = readFileSync(p, 'utf8').trim(); if (t) return t; } catch {}
  const t = randomBytes(24).toString('hex');
  writeFileSync(p, t + '\n', { mode: 0o600 });
  return t;
}
