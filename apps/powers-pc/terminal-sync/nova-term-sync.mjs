// Nova terminal sync — the Powers terminal, reachable from
// the phone app's terminal pane (and any other paired client).
//
// The PC Powers REPL session stays the single source of truth:
// a line sent here runs through the same handleInput path as a
// line typed in the PC terminal, and everything the terminal
// prints is captured into a ring buffer (see desktopLog in
// nova-powers.mjs) that clients poll with ?since=<n>. Typing
// on the PC shows up on the phone and vice versa — one session.
//
// Auth: a token file at ~/.nova-cli/term-token.txt (created on
// first start if absent, mirroring the pair-code pattern).
// Every endpoint requires header x-nova-term-token.
import http from 'node:http';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { homedir } from 'node:os';
import { randomBytes } from 'node:crypto';

const STORE = process.env.NOVA_LINK_HOME || join(homedir(), '.nova-cli');
const TOKEN_FILE = join(STORE, 'term-token.txt');

function loadOrCreateToken() {
  try {
    if (existsSync(TOKEN_FILE)) {
      const t = readFileSync(TOKEN_FILE, 'utf8').trim();
      if (t.length >= 16) return t;
    }
  } catch { /* fall through to create */ }
  mkdirSync(dirname(TOKEN_FILE), { recursive: true });
  const t = randomBytes(24).toString('hex');
  writeFileSync(TOKEN_FILE, t + '\n', { encoding: 'utf8', mode: 0o600 });
  return t;
}

export async function startNovaTermSync({ runLine, termLinesSince }) {
  const port = Number(process.env.NOVA_TERM_PORT || 17656);
  const token = loadOrCreateToken();
  let queue = Promise.resolve();
  const enqueue = (line) => {
    const task = queue.then(() => runLine(line), () => runLine(line));
    queue = task.catch(() => {});
    return task;
  };
  const send = (res, status, body) => {
    res.writeHead(status, { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' });
    res.end(JSON.stringify(body));
  };
  const server = http.createServer(async (req, res) => {
    const url = new URL(req.url || '/', 'http://127.0.0.1');
    if (req.headers['x-nova-term-token'] !== token) return send(res, 403, { error: 'Bad term token.' });
    if (req.method === 'GET' && url.pathname === '/term/state') {
      const since = Math.max(0, Number(url.searchParams.get('since') || 0) || 0);
      return send(res, 200, termLinesSince(since));
    }
    if (req.method === 'POST' && url.pathname === '/term/input') {
      let raw = '';
      for await (const part of req) {
        raw += part;
        if (raw.length > 65536) return send(res, 400, { error: 'Line too long.' });
      }
      let line = '';
      try { line = String(JSON.parse(raw).line || '').trim(); }
      catch { return send(res, 400, { error: 'Expected JSON {line}.' }); }
      if (!line) return send(res, 400, { error: 'Empty line.' });
      if (line === 'exit' || line === 'quit') return send(res, 400, { error: 'Exit is local-only; the synced session stays up.' });
      try {
        await enqueue(line);
        return send(res, 200, { ok: true });
      } catch (e) {
        return send(res, 500, { error: String(e?.message || e) });
      }
    }
    return send(res, 404, { error: 'Unknown endpoint.' });
  });
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(port, '0.0.0.0', resolve);
  });
  return { server, url: `http://0.0.0.0:${port}/term`, port };
}
