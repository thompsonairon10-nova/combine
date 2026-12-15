import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { join } from 'node:path';

const MCP_PROTOCOL = '2025-03-26';
const STORE = join(homedir(), '.nova-cli');
const CONFIG_FILE = join(STORE, 'droid-mcp-connection.json');
const DEFAULT_TIMEOUT_MS = 90_000;
let requestId = 1;

function readConnection() {
  try {
    const saved = JSON.parse(readFileSync(CONFIG_FILE, 'utf8'));
    const url = new URL(String(saved.url || ''));
    const token = String(saved.token || '').trim();
    if (!['http:', 'https:'].includes(url.protocol) || !url.pathname.endsWith('/mcp')) {
      return { error: `Droid MCP address must be an http(s) URL ending in /mcp. Update ${CONFIG_FILE}.` };
    }
    if (url.username || url.password || url.search || url.hash) {
      return { error: 'Droid MCP address cannot include credentials, query parameters, or a fragment.' };
    }
    if (!token) return { error: `Droid MCP key is missing. Run droid setup in Nova-Powers; it saves the key locally at ${CONFIG_FILE}.` };
    return { url: url.toString(), token };
  } catch {
    return { error: `Droid is not configured yet. Run droid setup in Nova-Powers, then use Droid's Tailscale MCP address and key. Config: ${CONFIG_FILE}.` };
  }
}

function savedAddress() {
  try {
    const saved = JSON.parse(readFileSync(CONFIG_FILE, 'utf8'));
    const url = new URL(String(saved.url || ''));
    if (['http:', 'https:'].includes(url.protocol) && url.pathname.endsWith('/mcp') && !url.username && !url.password && !url.search && !url.hash) {
      return url.toString();
    }
  } catch {}
  return '';
}

export function saveDroidAddress(address) {
  let url;
  try { url = new URL(String(address || '').trim()); }
  catch { return { ok: false, error: 'Enter a valid Droid MCP address.' }; }
  if (!['http:', 'https:'].includes(url.protocol) || !url.pathname.endsWith('/mcp') || url.username || url.password || url.search || url.hash) {
    return { ok: false, error: 'The Droid MCP address must be a plain http(s) URL ending in /mcp.' };
  }
  let token = '';
  try { token = String(JSON.parse(readFileSync(CONFIG_FILE, 'utf8')).token || ''); } catch {}
  mkdirSync(STORE, { recursive: true });
  writeFileSync(CONFIG_FILE, `${JSON.stringify({ name: 'Droid phone', url: url.toString(), token }, null, 2)}\n`, { mode: 0o600 });
  return { ok: true, configFile: CONFIG_FILE };
}

export function saveDroidConnection(address, key) {
  let url;
  try { url = new URL(String(address || '').trim()); }
  catch { return { ok: false, error: 'Enter the Droid MCP address shown by the phone-side setup.' }; }
  if (!['http:', 'https:'].includes(url.protocol) || !url.pathname.endsWith('/mcp')) {
    return { ok: false, error: 'The Droid MCP address must use http(s) and end in /mcp.' };
  }
  if (url.username || url.password || url.search || url.hash) {
    return { ok: false, error: 'The address cannot contain credentials, query parameters, or a fragment.' };
  }
  const token = String(key || '').trim();
  if (token.length < 16 || /[\r\n]/.test(token)) {
    return { ok: false, error: 'The MCP key was empty or too short; nothing was saved.' };
  }
  mkdirSync(STORE, { recursive: true });
  writeFileSync(CONFIG_FILE, `${JSON.stringify({ name: 'Droid phone', url: url.toString(), token }, null, 2)}\n`, { mode: 0o600 });
  return { ok: true, configFile: CONFIG_FILE };
}

function rpcMessage(body) {
  const text = String(body || '').trim();
  if (!text) return null;
  try { return JSON.parse(text); } catch {}
  let found = null;
  for (const line of text.split(/\r?\n/)) {
    const row = line.trim();
    if (!row.startsWith('data:')) continue;
    try { found = JSON.parse(row.slice(5).trim()); } catch {}
  }
  return found;
}

function redact(value, token) {
  return String(value || '').split(token).join('[redacted]').replace(/Bearer\s+[^\s,;]+/gi, 'Bearer [redacted]');
}

async function post(connection, payload, { sessionId = '', afterHandshake = false, timeoutMs = DEFAULT_TIMEOUT_MS } = {}) {
  const headers = {
    Accept: 'application/json, text/event-stream',
    'Content-Type': 'application/json',
    Authorization: `Bearer ${connection.token}`,
  };
  if (sessionId) headers['Mcp-Session-Id'] = sessionId;
  if (afterHandshake) headers['MCP-Protocol-Version'] = MCP_PROTOCOL;
  const response = await fetch(connection.url, {
    method: 'POST',
    headers,
    body: JSON.stringify(payload),
    signal: AbortSignal.timeout(timeoutMs),
    cache: 'no-store',
  });
  const body = await response.text();
  const message = rpcMessage(body);
  if (!response.ok) {
    const detail = message?.error?.message || body.slice(0, 160);
    throw new Error(`Droid MCP HTTP ${response.status}: ${redact(detail, connection.token)}`);
  }
  if (payload.method === 'notifications/initialized') return { message: null, sessionId: response.headers.get('mcp-session-id') || sessionId };
  if (!message) throw new Error('Droid MCP returned no readable JSON-RPC response.');
  if (message.error) throw new Error(`Droid MCP refused ${payload.method}: ${redact(message.error.message || 'unnamed protocol error', connection.token)}`);
  if (!message.result || typeof message.result !== 'object') throw new Error(`Droid MCP ${payload.method} response had no result.`);
  return { message: message.result, sessionId: response.headers.get('mcp-session-id') || sessionId };
}

async function callRpc(connection, method, params = {}, timeoutMs = DEFAULT_TIMEOUT_MS) {
  const init = await post(connection, {
    jsonrpc: '2.0', id: requestId++, method: 'initialize',
    params: { protocolVersion: MCP_PROTOCOL, capabilities: {}, clientInfo: { name: 'nova-powers', version: '1.0.0' } },
  });
  const sessionId = init.sessionId;
  await post(connection, { jsonrpc: '2.0', method: 'notifications/initialized' }, { sessionId, afterHandshake: true });
  const result = await post(connection, { jsonrpc: '2.0', id: requestId++, method, params }, { sessionId, afterHandshake: true, timeoutMs });
  return result.message;
}

export async function droidPhone(action = 'status', { name = '', arguments: toolArguments = {} } = {}) {
  const operation = String(action || 'status').trim().toLowerCase();
  if (!['status', 'tools', 'list', 'call'].includes(operation)) return { ok: false, error: 'Use droid status, droid tools, or a Droid MCP tool call.' };
  if (operation === 'call' && (!name || typeof name !== 'string')) return { ok: false, error: 'A Droid MCP tool name is required.' };
  if (operation === 'call' && (!toolArguments || typeof toolArguments !== 'object' || Array.isArray(toolArguments))) {
    return { ok: false, error: 'Droid MCP tool arguments must be an object.' };
  }
  const connection = readConnection();
  if (connection.error) return { ok: false, connected: false, error: connection.error };
  try {
    const listing = await callRpc(connection, 'tools/list');
    const tools = Array.isArray(listing.tools) ? listing.tools : [];
    if (operation === 'status') return { ok: true, connected: true, toolCount: tools.length, tools: tools.map(tool => tool.name) };
    if (operation === 'tools' || operation === 'list') {
      return { ok: true, tools: tools.map(({ name: toolName, description, inputSchema }) => ({ name: toolName, description, inputSchema })) };
    }
    if (!tools.some(tool => tool.name === name)) return { ok: false, error: `Droid did not advertise a tool named ${name}. Refresh with droid tools.` };
    const result = await callRpc(connection, 'tools/call', { name, arguments: toolArguments }, 180_000);
    return { ok: !result.isError, result };
  } catch (error) {
    return { ok: false, connected: false, error: redact(error?.message || String(error), connection.token) };
  }
}

export async function configureDroidFromPrompt(rl) {
  if (!rl || typeof rl.question !== 'function') return { ok: false, error: 'Run Droid setup from the interactive Nova-Powers terminal.' };
  const ask = prompt => new Promise(resolve => rl.question(prompt, resolve));
  const previousAddress = savedAddress();
  const enteredAddress = (await ask(`Droid MCP address${previousAddress ? ` [${previousAddress}]` : ''}: `)).trim();
  const address = enteredAddress || previousAddress;
  if (!address) return { ok: false, error: 'No address entered; nothing was changed.' };
  try {
    const url = new URL(address);
    if (!['http:', 'https:'].includes(url.protocol) || !url.pathname.endsWith('/mcp') || url.username || url.password || url.search || url.hash) {
      return { ok: false, error: 'Use a plain http(s) Droid MCP address ending in /mcp, without embedded credentials or query parameters.' };
    }
  } catch {
    return { ok: false, error: 'Enter a valid Droid MCP address; nothing was changed.' };
  }
  const originalWriter = rl._writeToOutput;
  let firstWrite = true;
  rl._writeToOutput = function (chunk) {
    if (firstWrite) {
      firstWrite = false;
      return originalWriter.call(this, chunk);
    }
    if (/[\r\n]/.test(chunk)) return originalWriter.call(this, chunk.includes('\r\n') ? '\r\n' : '\n');
  };
  let key = '';
  try {
    key = await ask('Droid MCP key (hidden): ');
  } finally {
    rl._writeToOutput = originalWriter;
  }
  const saved = saveDroidConnection(address, key);
  key = '';
  if (!saved.ok) return saved;
  return { ok: true, configFile: saved.configFile, message: 'Droid MCP settings saved locally. Use droid status to check the phone connection.' };
}
