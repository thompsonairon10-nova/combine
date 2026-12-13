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
import { existsSync, mkdirSync, readFileSync, writeFileSync, statSync } from 'node:fs';
import { execFile } from 'node:child_process';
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
  // Named sessions (owner order 2026-12-13): 'powers' is the
  // mirror session (delegates to the callbacks — the Mac
  // Powers terminal itself). Extra tabs are plain zsh shell
  // sessions living in this server, own cwd + buffer each.
  const shellSessions = new Map();
  let shellSeq = 0;
  const pushShell = (sess, text) => {
    for (const l of String(text).split('\n')) {
      sess.lines.push(l); sess.total++;
      if (sess.lines.length > 600) sess.lines.shift();
    }
  };
  const runShell = async (sess, line) => {
    pushShell(sess, `$ ${line}`);
    const cd = line.match(/^cd\s+(.+)$/);
    if (cd) {
      const target = cd[1].trim().replace(/^~(?=\/|$)/, homedir());
      const dest = target.startsWith('/') ? target : join(sess.cwd, target);
      try { if (statSync(dest).isDirectory()) { sess.cwd = dest; pushShell(sess, sess.cwd); return; } } catch {}
      pushShell(sess, `cd: no such directory: ${target}`); return;
    }
    await new Promise((resolve) => {
      execFile('/bin/zsh', ['-lc', line], { cwd: sess.cwd, timeout: 120000, maxBuffer: 1048576 },
        (e, stdout, stderr) => {
          const out = ((stdout || '') + (stderr || '')).replace(/\n$/, '');
          if (out) pushShell(sess, out);
          if (stderr) pushShell(sess, String(stderr).replace(/\n$/, ''));
          if (e && e.code !== undefined && e.code !== 0) pushShell(sess, `[exit ${e.code}]`);
          resolve();
        });
    });
  };
  const sessionList = () => [
    { id: 'powers', label: 'Powers', kind: 'mirror' },
    ...[...shellSessions.values()].map(x => ({ id: x.id, label: x.label, kind: 'shell' })),
  ];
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
    if (req.method === 'GET' && url.pathname === '/term/sessions') {
      return send(res, 200, { sessions: sessionList() });
    }
    if (req.method === 'POST' && url.pathname === '/term/sessions') {
      let rawB = '';
      for await (const part of req) { rawB += part; if (rawB.length > 4096) break; }
      let label = '';
      try { label = String(JSON.parse(rawB).label || '').trim(); } catch {}
      shellSeq++;
      const sess = { id: 'sh-' + randomBytes(4).toString('hex'), label: label || `Shell ${shellSeq}`, cwd: homedir(), lines: [], total: 0 };
      shellSessions.set(sess.id, sess);
      pushShell(sess, `zsh session on this Mac — cwd ${sess.cwd}`);
      return send(res, 200, { id: sess.id, label: sess.label, sessions: sessionList() });
    }
    if (req.method === 'GET' && url.pathname === '/term/state') {
      const since = Math.max(0, Number(url.searchParams.get('since') || 0) || 0);
      const sid = String(url.searchParams.get('session') || 'powers');
      const sh = sid === 'powers' ? null : shellSessions.get(sid);
      if (sid !== 'powers' && !sh) return send(res, 404, { error: 'Unknown session.' });
      if (!sh) return send(res, 200, termLinesSince(since));
      const start = Math.max(0, sh.total - sh.lines.length);
      const from = Math.max(0, since - start);
      return send(res, 200, { total: sh.total, lines: sh.lines.slice(from) });
    }
    if (req.method === 'POST' && url.pathname === '/term/input') {
      let raw = '';
      for await (const part of req) {
        raw += part;
        if (raw.length > 65536) return send(res, 400, { error: 'Line too long.' });
      }
      let line = '';
      let sessId = 'powers';
      try { const parsed = JSON.parse(raw); line = String(parsed.line || '').trim(); sessId = String(parsed.session || 'powers'); }
      catch { return send(res, 400, { error: 'Expected JSON {line}.' }); }
      if (!line) return send(res, 400, { error: 'Empty line.' });
      if (line === 'exit' || line === 'quit') return send(res, 400, { error: 'Exit is local-only; the synced session stays up.' });
      try {
        const sh = sessId === 'powers' ? null : shellSessions.get(sessId);
        if (sessId !== 'powers' && !sh) return send(res, 404, { error: 'Unknown session.' });
        if (sh) await runShell(sh, line); else await enqueue(line);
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
