#!/usr/bin/env node
// Antigravity <-> Nova-Powers MCP stdio bridge (pairing only, owner
// 2026-12-14). Antigravity launches this process over stdio; every
// JSON-RPC request is proxied to the existing Nova-Powers MCP HTTP
// server on 127.0.0.1:<port>/mcp. The bearer token is read at runtime
// from ~/.nova-cli/nova-powers-mcp-token.txt — it is never written
// into Antigravity's config, logs, or stdout. Stdout carries only
// JSON-RPC responses; diagnostics go to stderr.
// Additive only: the HTTP server, routes, pairing and token are
// untouched by this file.
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { homedir } from 'node:os';
import { createInterface } from 'node:readline';

const PORT_RAW = process.env.NOVA_MCP_PORT || '17658'; // Combine hosting: direct MCP daemon port (standalone defaults to its stream-proxy 17655) — documented parity exception
const PORT = Number(PORT_RAW);
// Harden: bind only to loopback and accept only a valid local port.
// Default 17655 matches nova-stream-server.mjs (mcpPort). Override via
// NOVA_MCP_PORT only when the server is intentionally on another port.
if (!Number.isInteger(PORT) || PORT < 1 || PORT > 65535) {
  process.stderr.write(`[nova-mcp-stdio-bridge] invalid NOVA_MCP_PORT: ${PORT_RAW}\n`);
  process.exit(2);
}
const URL_MCP = `http://127.0.0.1:${PORT}/mcp`;
const TOKEN_FILE = join(homedir(), '.nova-cli', 'nova-powers-mcp-token.txt');
const MAX_LINE_BYTES = 2 * 1024 * 1024; // 2 MiB cap; drop runaway lines
const FETCH_TIMEOUT_MS = 10 * 60 * 1000;

function readToken() {
  try {
    const t = readFileSync(TOKEN_FILE, 'utf8').trim();
    // basic sanity: bearer tokens here are non-empty, single-line
    return (t && !/[\r\n]/.test(t)) ? t : '';
  } catch { return ''; }
}

let token = readToken();
if (!token) {
  process.stderr.write(`[nova-mcp-stdio-bridge] no token at ${TOKEN_FILE}\n`);
}

async function forward(message) {
  const doFetch = async (tok) => fetch(URL_MCP, {
    method: 'POST',
    headers: {
      'content-type': 'application/json',
      'accept': 'application/json',
      'authorization': `Bearer ${tok}`,
    },
    body: JSON.stringify(message),
    signal: AbortSignal.timeout(FETCH_TIMEOUT_MS),
  });
  let res = await doFetch(token);
  if (res.status === 401) {
    // Token may have rotated since startup — re-read once and retry.
    const fresh = readToken();
    if (fresh && fresh !== token) {
      token = fresh;
      res = await doFetch(token);
    }
  }
  const text = await res.text();
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

function writeJson(obj) {
  // stdout is JSON-RPC only
  process.stdout.write(JSON.stringify(obj) + '\n');
}

let chain = Promise.resolve();
const rl = createInterface({ input: process.stdin, terminal: false });

rl.on('line', (line) => {
  const raw = String(line || '');
  if (Buffer.byteLength(raw, 'utf8') > MAX_LINE_BYTES) {
    process.stderr.write(`[nova-mcp-stdio-bridge] dropped oversized line (${Buffer.byteLength(raw,'utf8')} bytes)\n`);
    return;
  }
  const trimmed = raw.trim();
  if (!trimmed) return;
  chain = chain.then(async () => {
    let message;
    try { message = JSON.parse(trimmed); }
    catch { return; }
    if (!message || typeof message !== 'object' || Array.isArray(message)) return;
    const isNotification = message.id === undefined || String(message.method || '').startsWith('notifications/');
    // Never forward a request without a token (would just 401 and leak shape).
    if (!token) {
      token = readToken();
    }
    if (!token) {
      if (isNotification) return;
      writeJson({ jsonrpc: '2.0', id: message.id ?? null, error: { code: -32001, message: 'Nova-Powers MCP token unavailable; bridge refused to forward.' } });
      return;
    }
    try {
      const reply = await forward(message);
      if (isNotification) return; // notifications get no response
      if (reply && typeof reply === 'object') {
        writeJson(reply);
      } else {
        writeJson({
          jsonrpc: '2.0',
          id: message.id ?? null,
          error: { code: -32000, message: 'Nova-Powers MCP returned no JSON response.' },
        });
      }
    } catch (e) {
      if (isNotification) return;
      process.stderr.write(`[nova-mcp-stdio-bridge] forward failed: ${e?.message || e}\n`);
      writeJson({
        jsonrpc: '2.0',
        id: message.id ?? null,
        error: { code: -32000, message: `Bridge could not reach Nova-Powers MCP on 127.0.0.1:${PORT}: ${String(e?.message || e).slice(0, 200)}` },
      });
    }
  }).catch((e) => {
    try { process.stderr.write(`[nova-mcp-stdio-bridge] ${e?.message || e}\n`); } catch {}
  });
});

rl.on('close', () => {
  chain.finally(() => process.exit(0));
});
