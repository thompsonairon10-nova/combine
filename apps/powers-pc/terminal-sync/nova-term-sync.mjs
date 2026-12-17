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
import { existsSync, mkdirSync, readFileSync, writeFileSync, statSync, unlinkSync } from 'node:fs';
import { execFile, spawn } from 'node:child_process';
import { join, dirname } from 'node:path';
import { homedir } from 'node:os';
import { randomBytes } from 'node:crypto';
import { applySharedModelCommand, parseSharedModelCommand } from '../cli/nova-terminal-model.mjs';

const STORE = process.env.NOVA_STORE || join(homedir(), '.nova-cli');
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
  // Powers tabs (owner 2026-12-13): + New spawns a REAL
  // nova-powers CLI session on this Mac — exactly like a new
  // terminal window running nova-powers — with its own mirror
  // file (NOVA_TERMINAL_MIRROR_FILE) and stdin. Panel output =
  // that session's mirror tail; input = a line to its stdin.
  const powersTabs = new Map();
  let powersSeq = 1;
  const CLI_PATH = join(homedir(), 'Nova-Powers-CLI', 'nova-powers.mjs');
  const CLI_CWD = join(homedir(), 'Nova-Powers-CLI');
  function spawnPowersTab(sess) {
    const child = spawn(process.execPath, [CLI_PATH], {
      cwd: CLI_CWD,
      env: { ...process.env, NOVA_TERMINAL_MIRROR_FILE: sess.mirrorFile, NOVA_TERMINAL_MODEL_FOLLOW: '1' },
      stdio: ['pipe', 'pipe', 'pipe'],
    });
    sess.child = child;
    child.stdout.on('data', () => {});
    child.stderr.on('data', () => {});
    child.on('error', () => { sess.dead = true; });
    child.on('exit', () => { sess.dead = true; });
  }
  function powersTabState(sess, since) {
    let lines = [];
    try { lines = readFileSync(sess.mirrorFile, 'utf8').split('\n'); } catch { return { total: 0, lines: [] }; }
    const total = lines.length;
    if (since > 0 && since >= total) return { total, lines: [] };
    const from = since === 0 ? Math.max(0, total - 200) : since;
    return { total, lines: lines.slice(from) };
  }
  const allSessions = () => [
    ...sessionList(),
    ...[...powersTabs.values()].map(x => ({ id: x.id, label: x.label, kind: 'powers-tab' })),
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
      return send(res, 200, { sessions: allSessions() });
    }
    if (req.method === 'POST' && url.pathname === '/term/sessions') {
      let rawB = '';
      for await (const part of req) { rawB += part; if (rawB.length > 4096) break; }
      let label = ''; let kind = '';
      try { const parsedB = JSON.parse(rawB); label = String(parsedB.label || '').trim(); kind = String(parsedB.kind || '').trim(); } catch {}
      if (kind === 'shell') {
        shellSeq++;
        const sess = { id: 'sh-' + randomBytes(4).toString('hex'), label: label || `Shell ${shellSeq}`, cwd: homedir(), lines: [], total: 0 };
        shellSessions.set(sess.id, sess);
        pushShell(sess, `zsh session on this Mac — cwd ${sess.cwd}`);
        return send(res, 200, { id: sess.id, label: sess.label, sessions: allSessions() });
      }
      powersSeq++;
      const id = 'ps-' + randomBytes(4).toString('hex');
      mkdirSync(join(STORE, 'term-sessions'), { recursive: true });
      const sess = { id, label: label || `Powers ${powersSeq + 1}`, kind: 'powers-tab', mirrorFile: join(STORE, 'term-sessions', id + '.log'), child: null, dead: false };
      writeFileSync(sess.mirrorFile, '');
      powersTabs.set(id, sess);
      spawnPowersTab(sess);
      return send(res, 200, { id: sess.id, label: sess.label, sessions: allSessions() });
    }
    if (req.method === 'DELETE' && url.pathname.startsWith('/term/sessions/')) {
      const sid = decodeURIComponent(url.pathname.slice('/term/sessions/'.length));
      if (sid === 'powers') return send(res, 400, { error: 'Powers tab is pinned — it is your Mac terminal itself.' });
      const pt = powersTabs.get(sid);
      if (pt) {
        try { pt.child?.kill('SIGTERM'); } catch {}
        try { unlinkSync(pt.mirrorFile); } catch {}
        powersTabs.delete(sid);
        return send(res, 200, { ok: true, sessions: allSessions() });
      }
      if (shellSessions.delete(sid)) return send(res, 200, { ok: true, sessions: allSessions() });
      return send(res, 404, { error: 'Unknown session.' });
    }
    if (req.method === 'GET' && url.pathname === '/term/state') {
      const since = Math.max(0, Number(url.searchParams.get('since') || 0) || 0);
      const sid = String(url.searchParams.get('session') || 'powers');
      const sh = sid === 'powers' ? null : shellSessions.get(sid);
      const pt = sid === 'powers' ? null : powersTabs.get(sid);
      if (sid !== 'powers' && !sh && !pt) return send(res, 404, { error: 'Unknown session.' });
      if (pt) return send(res, 200, powersTabState(pt, since));
      if (!sh) return send(res, 200, termLinesSince(since));
      const start = Math.max(0, sh.total - sh.lines.length);
      const from = Math.max(0, since - start);
      return send(res, 200, { total: sh.total, lines: sh.lines.slice(from) });
    }
    if (req.method === 'POST' && url.pathname === '/term/clear') {
      // Owner 2026-12-14: clear one session's messages on the PC.
      // powers mirror -> truncate the mirror log the callback reads;
      // powers tabs -> truncate their mirror file; shell tabs ->
      // drop the in-memory ring. Pairing/ledger/connections untouched.
      let rawC = '';
      for await (const part of req) { rawC += part; if (rawC.length > 4096) break; }
      let sessId = 'powers';
      try { sessId = String(JSON.parse(rawC).session || 'powers'); } catch {}
      try {
        if (sessId === 'powers') {
          try { writeFileSync(join(STORE, 'terminal-mirror.log'), ''); } catch {}
          return send(res, 200, { ok: true, session: sessId });
        }
        const pt = powersTabs.get(sessId);
        if (pt) { try { writeFileSync(pt.mirrorFile, ''); } catch {} return send(res, 200, { ok: true, session: sessId }); }
        const sh = shellSessions.get(sessId);
        if (sh) { sh.lines = []; sh.total = 0; return send(res, 200, { ok: true, session: sessId }); }
        return send(res, 404, { error: 'Unknown session.' });
      } catch (e) { return send(res, 500, { error: String(e?.message || e) }); }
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
        const pt = sessId === 'powers' ? null : powersTabs.get(sessId);
        if (sessId !== 'powers' && !sh && !pt) return send(res, 404, { error: 'Unknown session.' });
        // The phone's model picker targets the canonical Mac Powers session
        // from every tab. Keep the shared selection file current for the main
        // REPL and spawned Powers tabs; shell tabs never receive this control.
        const modelCommand = /^(?:\/local\b|\/(?:openrouter|or|cloud)\b)/i.test(line);
        let modelSwitch = null;
        if (pt && (pt.dead || !pt.child)) return send(res, 503, { error: 'This Powers session ended — start a new one with + New.' });
        if (sessId === 'powers' || pt) {
          modelSwitch = applySharedModelCommand(STORE, line);
        }
        if (pt) {
          if (modelCommand && !modelSwitch) return send(res, 400, { error: 'Invalid model selection.' });
          pt.child.stdin.write(line + '\n');
        } else if (sessId === 'powers' && modelCommand) {
          // A validated model switch is consumed by the shared selection file;
          // never enqueue it as an LLM task. Reject malformed model commands too.
          if (!modelSwitch) return send(res, 400, { error: 'Invalid model selection.' });
        } else if (sh) await runShell(sh, line); else await enqueue(line);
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
