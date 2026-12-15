#!/usr/bin/env node
/**
 * nova-antigravity-mcp.mjs — DIRECT Nova-phone <-> Antigravity link.
 *
 * A tiny authenticated HTTP MCP server on this PC that exposes Google
 * Antigravity (agy / agentapi, via ./nova-antigravity.mjs) as MCP tools.
 * The Nova phone app adds it in Settings > Connectors > MCP servers
 * (name "Antigravity", http://100.109.8.46:17663/mcp or the tailnet
 * hostname, Bearer token from ~/.nova-cli/antigravity-link-token.txt)
 * and Nova can then call Antigravity herself, directly — no relay
 * through the Sister terminal agent.
 *
 * Independent of nova-powers.mjs / nova-tools.mjs (untouched by this
 * file): it only imports antigravityAction from ./nova-antigravity.mjs.
 * The bearer token is generated once (0600 file, never logged, never
 * printed) and required on every POST /mcp call. GET /health is the
 * only unauthenticated route and exposes nothing but service status.
 *
 * Sandboxed by default inside antigravityAction; this server never
 * passes --dangerously-skip-permissions.
 */
import http from 'node:http';
import { readFileSync, writeFileSync, existsSync, mkdirSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { homedir } from 'node:os';
import { randomBytes, timingSafeEqual } from 'node:crypto';
import { antigravityAction } from './nova-antigravity.mjs';

const PORT = Number(process.env.NOVA_ANTIGRAVITY_MCP_PORT || 17663);
const HOST = process.env.NOVA_ANTIGRAVITY_MCP_HOST || '0.0.0.0';
const TOKEN_FILE = process.env.NOVA_ANTIGRAVITY_LINK_TOKEN_FILE || join(homedir(), '.nova-cli', 'antigravity-link-token.txt');
const PROTOCOL = '2025-03-26';

function ensureToken() {
  try {
    const t = readFileSync(TOKEN_FILE, 'utf8').trim();
    if (t.length >= 16) return t;
  } catch {}
  const t = randomBytes(24).toString('hex');
  try { mkdirSync(dirname(TOKEN_FILE), { recursive: true }); } catch {}
  writeFileSync(TOKEN_FILE, t + '\n', { mode: 0o600 });
  return t;
}
const TOKEN = ensureToken();

function tokenOk(req) {
  const h = String(req.headers.authorization || '');
  const m = h.match(/^Bearer\s+(.+)$/i);
  if (!m) return false;
  const a = Buffer.from(m[1].trim());
  const b = Buffer.from(TOKEN);
  return a.length === b.length && timingSafeEqual(a, b);
}
function redact(text = '') {
  let s = String(text ?? '');
  s = s.replace(/(Bearer\s+)[A-Za-z0-9._\-~+/=]+/gi, '$1[redacted]');
  s = s.replace(/sk[-_][A-Za-z0-9_-]{8,}/g, '[redacted-key]');
  s = s.replace(/[0-9a-f]{64,}/gi, '[redacted-hex]');
  s = s.replace(/((?:api[_-]?key|token|secret|password)\s*[:=]\s*)([^\s"',`]+)/gi, '$1[redacted]');
  return s;
}
const redactDeep = (x) => typeof x === 'string' ? redact(x) : Array.isArray(x) ? x.map(redactDeep) : (x && typeof x === 'object' ? Object.fromEntries(Object.entries(x).map(([k, v]) => [k, redactDeep(v)])) : x);

const TOOLS = [
  { name: 'antigravity_status', description: 'Antigravity (agy) status on the PC: version, install, MCP pairing, conversation count, sign-in hint. Read-only.', inputSchema: { type: 'object', properties: {}, additionalProperties: true } },
  { name: 'antigravity_ask', description: 'Ask Google Antigravity (agy -p one-shot) to do/review something on the PC and return its reply. Sandboxed by default. Needs the owner one-time agy Google sign-in.', inputSchema: { type: 'object', properties: { prompt: { type: 'string' }, model: { type: 'string' }, timeoutMs: { type: 'number' }, cwd: { type: 'string' } }, required: ['prompt'], additionalProperties: true } },
  { name: 'antigravity_new', description: 'Start a new Antigravity agentapi conversation on the PC with an opening prompt; returns conversationId to continue with antigravity_send.', inputSchema: { type: 'object', properties: { prompt: { type: 'string' }, model: { type: 'string' }, title: { type: 'string' }, label: { type: 'string' } }, required: ['prompt'], additionalProperties: true } },
  { name: 'antigravity_send', description: 'Send a follow-up message to an existing Antigravity conversation (by conversationId from antigravity_new) and return its reply.', inputSchema: { type: 'object', properties: { conversationId: { type: 'string' }, content: { type: 'string' }, asUser: { type: 'boolean' }, model: { type: 'string' } }, required: ['conversationId', 'content'], additionalProperties: true } },
  { name: 'antigravity_metadata', description: 'Get metadata for an Antigravity conversation on the PC by conversationId.', inputSchema: { type: 'object', properties: { conversationId: { type: 'string' } }, required: ['conversationId'], additionalProperties: true } },
];

function callTool(name, args = {}) {
  const a = args && typeof args === 'object' ? args : {};
  switch (name) {
    case 'antigravity_status': return antigravityAction({ action: 'status' });
    case 'antigravity_ask': return antigravityAction({ action: 'ask', prompt: a.prompt, model: a.model, timeoutMs: a.timeoutMs, cwd: a.cwd });
    case 'antigravity_new': return antigravityAction({ action: 'new', prompt: a.prompt, model: a.model, title: a.title, label: a.label });
    case 'antigravity_send': return antigravityAction({ action: 'send', conversationId: a.conversationId || a.recipientId, content: a.content || a.text, asUser: a.asUser, model: a.model });
    case 'antigravity_metadata': return antigravityAction({ action: 'metadata', conversationId: a.conversationId || a.id });
    default: return { ok: false, error: `Unknown tool ${name}. Use antigravity_status|antigravity_ask|antigravity_new|antigravity_send|antigravity_metadata.` };
  }
}

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url || '/', 'http://localhost');
  const sendJson = (status, obj) => {
    const body = JSON.stringify(obj);
    res.writeHead(status, { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(body) });
    res.end(body);
  };
  try {
    if (req.method === 'GET' && url.pathname === '/health') {
      return sendJson(200, { ok: true, service: 'nova-antigravity-mcp', protocol: PROTOCOL, tools: TOOLS.map(t => t.name) });
    }
    if (url.pathname !== '/mcp') return sendJson(404, { ok: false, error: 'not found — POST /mcp for MCP calls, GET /health for status' });
    if (req.method !== 'POST') return sendJson(405, { jsonrpc: '2.0', id: null, error: { code: -32000, message: 'Use POST /mcp' } });
    if (!tokenOk(req)) return sendJson(401, { jsonrpc: '2.0', id: null, error: { code: -32001, message: 'Bearer token missing or invalid.' } });
    let raw = '';
    req.setEncoding('utf8');
    for await (const chunk of req) { raw += chunk; if (raw.length > 1024 * 1024) break; }
    let msg;
    try { msg = JSON.parse(raw || '{}'); } catch { return sendJson(400, { jsonrpc: '2.0', id: null, error: { code: -32700, message: 'Parse error' } }); }
    const id = msg.id;
    const reply = (result) => sendJson(200, { jsonrpc: '2.0', id, result });
    const replyErr = (code, message) => sendJson(200, { jsonrpc: '2.0', id, error: { code, message } });
    if (id === undefined || id === null) { res.writeHead(202, { 'Content-Length': 0 }); return res.end(); } // notification
    switch (msg.method) {
      case 'initialize':
        return reply({
          protocolVersion: PROTOCOL,
          capabilities: { tools: { listChanged: false } },
          serverInfo: { name: 'Nova-Antigravity', version: '1.0.0' },
          instructions: 'Direct Nova-phone <-> Antigravity link (owner-paired). Use antigravity_status for discovery; antigravity_ask for one-shot work; antigravity_new/send/metadata for continuing conversations. Sandboxed by default. If a call returns an auth/sign-in error, tell the owner to run `agy login` once in a Mac Terminal — never claim Antigravity ran.',
        });
      case 'ping': return reply({});
      case 'tools/list': return reply({ tools: TOOLS });
      case 'tools/call': {
        const name = String(msg.params?.name || '');
        const result = callTool(name, msg.params?.arguments || {});
        const safe = redactDeep(result);
        return reply({ content: [{ type: 'text', text: JSON.stringify(safe) }], isError: !result?.ok });
      }
      default: return replyErr(-32601, `Method not found: ${msg.method}`);
    }
  } catch (e) {
    try { sendJson(500, { jsonrpc: '2.0', id: null, error: { code: -32603, message: redact(e?.message || String(e)) } }); } catch {}
  }
});

server.on('error', (e) => {
  if (e && e.code === 'EADDRINUSE') { process.stderr.write(`[nova-antigravity-mcp] port ${PORT} already in use; another instance is serving — exiting.\n`); process.exit(0); }
  process.stderr.write(`[nova-antigravity-mcp] server error: ${e?.message || e}\n`);
});
server.listen(PORT, HOST, () => {
  process.stderr.write(`[nova-antigravity-mcp] listening on ${HOST}:${PORT}/mcp (token file ${TOKEN_FILE})\n`);
});
for (const sig of ['SIGTERM', 'SIGINT']) process.on(sig, () => { try { server.close(() => process.exit(0)); } catch { process.exit(0); } setTimeout(() => process.exit(0), 1500).unref(); });
