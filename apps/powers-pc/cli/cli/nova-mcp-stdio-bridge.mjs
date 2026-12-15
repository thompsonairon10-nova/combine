#!/usr/bin/env node
// Antigravity <-> Nova-Powers MCP stdio bridge (pairing only, owner
// 2026-12-14). Antigravity launches this process over stdio; every
// JSON-RPC request is proxied to the existing Nova-Powers MCP HTTP
// server on 127.0.0.1:17658/mcp. The bearer token is read at runtime
// from ~/.nova-cli/nova-powers-mcp-token.txt — it is never written
// into Antigravity's config, logs, or stdout. Stdout carries only
// JSON-RPC responses; diagnostics go to stderr.
// Additive only: the HTTP server, routes, pairing and token are
// untouched by this file.
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { homedir } from 'node:os';
import { createInterface } from 'node:readline';

const PORT = Number(process.env.NOVA_MCP_PORT || 17658);
const URL_MCP = `http://127.0.0.1:${PORT}/mcp`;
const TOKEN_FILE = join(homedir(), '.nova-cli', 'nova-powers-mcp-token.txt');

function readToken() {
  try { return readFileSync(TOKEN_FILE, 'utf8').trim(); } catch { return ''; }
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
    signal: AbortSignal.timeout(10 * 60 * 1000),
  });
  let res = await doFetch(token);
  if (res.status === 401) {
    // Token may have rotated since startup — re-read once and retry.
    token = readToken();
    res = await doFetch(token);
  }
  const text = await res.text();
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

let chain = Promise.resolve();
const rl = createInterface({ input: process.stdin, terminal: false });

rl.on('line', (line) => {
  const trimmed = String(line || '').trim();
  if (!trimmed) return;
  chain = chain.then(async () => {
    let message;
    try { message = JSON.parse(trimmed); }
    catch { return; }
    const isNotification = message.id === undefined || String(message.method || '').startsWith('notifications/');
    try {
      const reply = await forward(message);
      if (isNotification) return; // notifications get no response
      if (reply && typeof reply === 'object') {
        process.stdout.write(JSON.stringify(reply) + '\n');
      } else {
        process.stdout.write(JSON.stringify({
          jsonrpc: '2.0',
          id: message.id ?? null,
          error: { code: -32000, message: 'Nova-Powers MCP returned no JSON response.' },
        }) + '\n');
      }
    } catch (e) {
      if (isNotification) return;
      process.stderr.write(`[nova-mcp-stdio-bridge] forward failed: ${e?.message || e}\n`);
      process.stdout.write(JSON.stringify({
        jsonrpc: '2.0',
        id: message.id ?? null,
        error: { code: -32000, message: `Bridge could not reach Nova-Powers MCP on 127.0.0.1:${PORT}: ${String(e?.message || e).slice(0, 200)}` },
      }) + '\n');
    }
  }).catch((e) => {
    try { process.stderr.write(`[nova-mcp-stdio-bridge] ${e?.message || e}\n`); } catch {}
  });
});

rl.on('close', () => {
  chain.finally(() => process.exit(0));
});
