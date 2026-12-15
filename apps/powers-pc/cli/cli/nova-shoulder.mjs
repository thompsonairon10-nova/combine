#!/usr/bin/env node
/**
 * nova-shoulder.mjs — Sister's shoulder-watch over the owner's other
 * terminal apps and processes on this computer.
 *
 * Sister runs as the owner (her terminal) or root (her daemons), so she can
 * SEE what other apps are doing from the files/processes they leave behind:
 *   - OpenCode sessions (SQLite ~/.local/share/opencode/opencode.db, read-only)
 *   - every running process/app (pid, tty, cpu, mem, command)
 *   - shell history tail, launchd services she owns, git repo states
 * and HELP from that view: read transcripts/logs, fix the same files,
 * leave notes for the other app's next turn (OUT/nova-notes.md).
 * She can also KILL a stuck app — guarded: exact pid, explicit --confirm,
 * system/self processes refused, verified gone afterwards.
 *
 * It does NOT inject into a running OpenCode/TUI session mid-turn (no such
 * channel exists), and it does not bypass macOS passwords/TCC. For plain
 * GUI terminals with no transcript file, `shot` does a best-effort
 * screencapture (needs Screen Recording permission; may fail).
 *
 * Modes: snapshot | latest | status | apps | installs | note <text> | notes |
 *        shot | kill <pid> --confirm [--signal=TERM] | stop | watch [--interval=ms]
 * Installs: full inventory (apps, launch agents/daemons, npm globals, bin
 * dirs) + recent (7d) list; the watch loop events any install/remove live.
 * Output dir: $NOVA_SHOULDER_DIR or ~/.nova-cli/shoulder
 *   latest.md, snapshot.json, events.jsonl (watch mode), watch.pid,
 *   nova-notes.md (Sister's help notes for other apps / next turns)
 */
import { execFileSync } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, writeFileSync, appendFileSync, statSync, lstatSync, readdirSync, renameSync } from 'node:fs';
import { join, basename } from 'node:path';
import { homedir } from 'node:os';

const HOME = homedir();
const OUT = process.env.NOVA_SHOULDER_DIR || join(HOME, '.nova-cli', 'shoulder');
const DBPATH = process.env.NOVA_OPENCODE_DB || join(HOME, '.local', 'share', 'opencode', 'opencode.db');
const REPOS = (process.env.NOVA_SHOULDER_REPOS || 'Nova-Powers-CLI,nova,combine,hermes-agent')
  .split(',').map(s => s.trim()).filter(Boolean).map(r => join(HOME, r));
const TERMINAL_RE = /opencode|hermes|codex|claude|^Terminal$|iTerm|wezterm|kitty|alacritty|ghostty|^Code$|Code Helper|python|node|^zsh$|^bash$|^fish$/i;
const BLOCKED_KILL = new Set(['launchd', 'kernel_task', 'WindowServer', 'loginwindow', 'Finder', 'Dock', 'SystemUIServer', 'configd', 'mds', 'mdworker', 'bluetoothd', 'coreaudiod', 'tccd', 'distnoted', 'powerd', 'syslogd', 'opendirectoryd', 'securityd', 'notifyd', 'logd', 'diskarbitrationd', 'thermalmonitord', 'fseventsd', 'watchdogd', 'apsd', 'nesessionmanager', 'nsurlsessiond', 'cfprefsd', 'UserEventAgent']);

// ---------- helpers ----------
function redact(text = '') {
  let s = String(text ?? '');
  s = s.replace(/(Bearer\s+)[A-Za-z0-9._\-~+/=]+/gi, '$1[redacted]');
  s = s.replace(/sk[-_][A-Za-z0-9_-]{8,}/g, '[redacted-key]');
  s = s.replace(/\bsk_[A-Za-z0-9]+/g, '[redacted-key]');
  s = s.replace(/[0-9a-f]{64,}/gi, '[redacted-hex]');
  s = s.replace(/-----BEGIN [^-]+-----.*?-----END [^-]+-----/gs, '[redacted-key-block]');
  s = s.replace(/((?:api[_-]?key|token|secret|password|passwd)\s*[:=]\s*)([^\s"',`]+)/gi, '$1[redacted]');
  s = s.replace(/NOVA1-[A-Za-z0-9_-]+/g, '[redacted-pair-code]');
  return s;
}
const clip = (s, n) => { const t = redact(String(s ?? '')).replace(/\s+/g, ' ').trim(); return t.length > n ? t.slice(0, n) + '…' : t; };
const iso = (ms) => { try { return new Date(Number(ms)).toISOString(); } catch { return String(ms ?? ''); } };
const esc = (s) => String(s ?? '').replace(/'/g, "''");
function ensureOut() { try { mkdirSync(OUT, { recursive: true }); } catch {} }
function run(file, args, opts = {}) {
  return execFileSync(file, args, { encoding: 'utf8', timeout: opts.timeout || 15000, maxBuffer: 1024 * 1024 * 8, ...opts }).toString();
}

// ---------- OpenCode DB (read-only; node:sqlite first, sqlite3 CLI fallback) ----------
let sqliteMod = null;
async function dbQuery(sql, params = []) {
  if (!existsSync(DBPATH)) throw new Error(`OpenCode DB not found at ${DBPATH}`);
  try {
    if (!sqliteMod) sqliteMod = await import('node:sqlite');
    const db = new sqliteMod.DatabaseSync(DBPATH, { readOnly: true });
    try {
      const stmt = db.prepare(sql);
      return params.length ? stmt.all(...params) : stmt.all();
    } finally { try { db.close(); } catch {} }
  } catch (e1) {
    try {
      const out = run('/usr/bin/sqlite3', ['-readonly', '-json', DBPATH, sql], { timeout: 15000 });
      return out.trim() ? JSON.parse(out) : [];
    } catch (e2) {
      throw new Error(`OpenCode DB unreadable (node:sqlite: ${e1?.message || e1}; sqlite3: ${e2?.message || e2})`);
    }
  }
}
async function opencodeView() {
  const sessions = await dbQuery('SELECT id, title, directory, time_created, time_updated, time_busy FROM session_v2 ORDER BY time_updated DESC LIMIT 8');
  const view = [];
  for (const s of sessions.slice(0, 5)) {
    const id = String(s.id);
    let user = [], assistant = [], toolErrors = [];
    try {
      const rows = await dbQuery(`SELECT seq, time_created, data FROM session_message WHERE session_id='${esc(id)}' AND type='user' ORDER BY seq DESC LIMIT 3`);
      user = rows.map(r => { try { return { seq: r.seq, at: iso(r.time_created), text: clip(JSON.parse(r.data)?.text || '', 400) }; } catch { return null; } }).filter(x => x && x.text).reverse();
    } catch {}
    try {
      const rows = await dbQuery(`SELECT time_created, data FROM session_part WHERE session_id='${esc(id)}' AND type='text' ORDER BY time_created DESC LIMIT 3`);
      assistant = rows.map(r => { try { return { at: iso(r.time_created), text: clip(JSON.parse(r.data)?.text || '', 400) }; } catch { return null; } }).filter(x => x && x.text).reverse();
    } catch {}
    try {
      const rows = await dbQuery(`SELECT data FROM session_part WHERE session_id='${esc(id)}' AND type='tool' ORDER BY time_created DESC LIMIT 25`);
      toolErrors = rows.map(r => { try { const d = JSON.parse(r.data); const st = d?.state || {}; return st.status === 'error' ? { tool: d.name || 'tool', error: clip(st.error?.message || st.error || '', 220) } : null; } catch { return null; } }).filter(Boolean).slice(0, 3);
    } catch {}
    view.push({
      id, title: clip(s.title || '(untitled)', 120), directory: String(s.directory || ''),
      createdAt: iso(s.time_created), updatedAt: iso(s.time_updated), busy: s.time_busy ? iso(s.time_busy) : null,
      lastUser: user, lastAssistant: assistant, recentToolErrors: toolErrors,
    });
  }
  return view;
}

// ---------- processes / apps ----------
function processList() {
  if (process.platform === 'win32') {
    try {
      const out = run('powershell.exe', ['-NoProfile', '-Command', "Get-Process | Select-Object Id,ProcessName,@{n='CPU';e={[math]::Round($_.CPU,1)}},@{n='MemMB';e={[math]::Round($_.WorkingSet64/1MB)}} | Sort-Object MemMB -Descending | Select-Object -First 60 | ConvertTo-Csv -NoTypeInformation"], { timeout: 20000 });
      return out.trim().split(/\r?\n/).slice(1).map(l => { const c = l.split(','); return { pid: Number(c[0]), comm: c[1] || '', cpu: c[2] || '', memMB: c[3] || '' }; }).filter(p => p.pid);
    } catch { return []; }
  }
  try {
    const out = run('/bin/ps', ['-eo', 'pid,ppid,tty,%cpu,%mem,etime,comm']);
    return out.trim().split('\n').slice(1).map(l => {
      const m = l.trim().match(/^(\d+)\s+(\d+)\s+(\S+)\s+([\d.]+)\s+([\d.]+)\s+(\S+)\s+(.+)$/);
      if (!m) return null;
      return { pid: Number(m[1]), ppid: Number(m[2]), tty: m[3], cpu: m[4], mem: m[5], etime: m[6], comm: basename(m[7].trim()) };
    }).filter(Boolean);
  } catch { return []; }
}
function terminalApps(procs) {
  return procs.filter(p => TERMINAL_RE.test(p.comm || '') && !/nova-shoulder/.test(p.comm || '')).slice(0, 30);
}
function launchServices() {
  if (process.platform !== 'darwin') return [];
  try {
    const out = run('/bin/launchctl', ['list'], { timeout: 10000 });
    return out.trim().split('\n').map(l => l.trim()).filter(l => /nova|opencode|hermes/i.test(l)).slice(0, 20);
  } catch { return []; }
}
function historyTail() {
  try {
    const raw = readFileSync(join(HOME, '.zsh_history'), 'utf8');
    return raw.trim().split('\n').slice(-6).map(l => clip(l.replace(/^:\d+:\d+;/, ''), 160)).filter(Boolean);
  } catch { return []; }
}
function repoStates() {
  const states = [];
  for (const repo of REPOS) {
    if (!existsSync(join(repo, '.git'))) continue;
    try {
      const out = run(process.platform === 'win32' ? 'git.exe' : 'git', ['-C', repo, 'status', '--porcelain=v1', '-b'], { timeout: 20000 });
      const lines = out.trim().split('\n').filter(Boolean);
      states.push({ repo: basename(repo), branchLine: clip(lines[0] || '', 140), changedFiles: Math.max(0, lines.length - 1) });
    } catch (e) { states.push({ repo: basename(repo), error: clip(e?.message || e, 140) }); }
  }
  return states;
}

// ---------- installs inventory (anything installed, she knows) ----------
function dirNames(dir) { try { return readdirSync(dir); } catch { return []; } }
function installNames() {
  const npm = [];
  try {
    const versions = dirNames(join(HOME, '.nvm', 'versions', 'node'));
    for (const v of versions) {
      const nm = join(HOME, '.nvm', 'versions', 'node', v, 'lib', 'node_modules');
      for (const p of dirNames(nm)) if (p !== '.bin') npm.push(p.startsWith('@') ? `${p}/*(${dirNames(join(nm, p)).join(',')})` : p);
    }
  } catch {}
  return {
    apps: [...dirNames('/Applications'), ...dirNames(join(HOME, 'Applications'))].filter(x => x !== '.DS_Store').sort(),
    launchAgents: [...dirNames(join(HOME, 'Library', 'LaunchAgents')), ...dirNames('/Library/LaunchAgents'), ...dirNames('/Library/LaunchDaemons')].sort(),
    npmGlobal: npm.sort(),
  };
}
function installsInventory() {
  const days = Math.max(1, Number(process.env.NOVA_SHOULDER_INSTALL_DAYS || 7));
  const cutoff = Date.now() - days * 864e5;
  const recentIn = (dirs) => {
    const out = [];
    for (const dir of dirs) for (const name of dirNames(dir)) { if (name === '.DS_Store') continue;
      const p = join(dir, name);
      try { const mt = lstatSync(p).mtimeMs; if (mt >= cutoff) out.push({ name, dir, modifiedAt: iso(mt) }); } catch {}
    }
    return out.sort((a, b) => String(b.modifiedAt).localeCompare(String(a.modifiedAt))).slice(0, 60);
  };
  const names = installNames();
  return {
    checkedAt: new Date().toISOString(), windowDays: days,
    apps: { total: names.apps.length, recent: recentIn(['/Applications', join(HOME, 'Applications')]) },
    launchAgents: { total: names.launchAgents.length, recent: recentIn([join(HOME, 'Library', 'LaunchAgents'), '/Library/LaunchAgents', '/Library/LaunchDaemons']) },
    npmGlobal: { packages: names.npmGlobal, count: names.npmGlobal.length },
    binRecent: recentIn(['/usr/local/bin', '/opt/homebrew/bin', join(HOME, '.local', 'bin')]),
  };
}
function installDiff(prev, next) {
  const diffs = [];
  for (const k of ['apps', 'launchAgents', 'npmGlobal']) {
    const a = new Set(prev?.[k] || []), b = new Set(next?.[k] || []);
    const added = [...b].filter(x => !a.has(x)), removed = [...a].filter(x => !b.has(x));
    if (added.length) diffs.push(`${k} installed: ${added.join(', ')}`);
    if (removed.length) diffs.push(`${k} removed: ${removed.join(', ')}`);
  }
  return diffs;
}

// ---------- snapshot / render ----------
async function buildSnapshot() {
  let oc = [], ocError = null;
  try { oc = await opencodeView(); } catch (e) { ocError = clip(e?.message || e, 300); }
  const procs = processList();
  return {
    generatedAt: new Date().toISOString(), host: process.platform,
    opencode: { db: DBPATH, available: !ocError, error: ocError, sessions: oc },
    terminalApps: terminalApps(procs),
    launchServices: launchServices(),
    shellHistoryTail: historyTail(),
    repos: repoStates(),
    installs: (() => { try { return installsInventory(); } catch (e) { return { error: clip(e?.message || e, 200) }; } })(),
  };
}
function renderMd(s) {
  const L = [];
  L.push(`# Shoulder watch — Sister snapshot ${s.generatedAt}`, '');
  L.push(`Host: ${s.host} · DB: ${s.opencode.db} · mode: ${s.opencode.available ? 'readable' : 'UNAVAILABLE: ' + s.opencode.error}`, '');
  L.push('## OpenCode / terminal-app sessions (latest first)', '');
  if (!s.opencode.sessions.length) L.push('- none readable', '');
  for (const x of s.opencode.sessions) {
    L.push(`### ${x.title}  (${x.id})`);
    L.push(`- dir: ${x.directory} · updated: ${x.updatedAt}${x.busy ? ' · busy since ' + x.busy : ''}`);
    for (const u of x.lastUser) L.push(`- owner: ${u.text}`);
    for (const a of x.lastAssistant) L.push(`- app: ${a.text}`);
    for (const e of x.recentToolErrors) L.push(`- tool error: ${e.tool}: ${e.error}`);
    L.push('');
  }
  L.push('## Terminal-ish apps running now', '');
  if (!s.terminalApps.length) L.push('- none matched', '');
  for (const p of s.terminalApps) L.push(`- pid ${p.pid} ${p.comm} tty=${p.tty || '?'} cpu=${p.cpu ?? '?'} mem=${p.mem ?? p.memMB ?? '?'} etime=${p.etime || '?'}`);
  L.push('');
  if (s.launchServices.length) { L.push('## launchd services (nova/opencode/hermes)', ''); for (const l of s.launchServices) L.push(`- ${clip(l, 160)}`); L.push(''); }
  L.push('## Shell history (tail, redacted)', '');
  for (const h of s.shellHistoryTail) L.push(`- ${h}`);
  L.push('', '## Git repos', '');
  for (const r of s.repos) L.push(r.error ? `- ${r.repo}: ERROR ${r.error}` : `- ${r.repo}: ${r.branchLine} (${r.changedFiles} changed file(s))`);
  L.push('', '## Installs — anything installed here, Sister knows', '');
  if (s.installs?.error) L.push(`- installs scan error: ${s.installs.error}`, '');
  else if (s.installs) {
    L.push(`- apps total: ${s.installs.apps.total} · launch agents/daemons total: ${s.installs.launchAgents.total} · npm global packages: ${s.installs.npmGlobal.count} (${s.installs.npmGlobal.packages.join(', ') || 'none'})`);
    const rec = [...s.installs.apps.recent.map(x => `app ${x.name} (${x.modifiedAt})`), ...s.installs.launchAgents.recent.map(x => `service ${x.name} (${x.modifiedAt})`), ...s.installs.binRecent.map(x => `bin ${x.name} (${x.modifiedAt})`)];
    L.push(rec.length ? `- installed/modified in last ${s.installs.windowDays}d:\n${rec.map(x => '  - ' + x).join('\n')}` : `- nothing installed/modified in last ${s.installs.windowDays}d`, '');
  }
  L.push('## How Sister helps from here', '',
    '- Read the transcript above, then do the fix yourself (same files/tools you already have): edit, run, verify.',
    '- Leave a note for the other app/owner: `node cli/nova-shoulder.mjs note "…"` → shoulder/nova-notes.md (picked up next turn; no mid-turn injection exists).',
    '- Plain GUI terminal with no transcript: `shot` screencapture (best-effort, needs Screen Recording permission), or computer tool windows/screenshot on Windows.',
    '- Stuck app: `kill <pid> --confirm` (exact pid from `apps`; system/self refused; verified afterwards).',
    '');
  return L.join('\n');
}
function writeSnapshot(snap) {
  ensureOut();
  writeFileSync(join(OUT, 'latest.md'), renderMd(snap));
  writeFileSync(join(OUT, 'snapshot.json'), JSON.stringify(snap, null, 2));
}

// ---------- watch loop ----------
async function sessionSeqState() {
  const state = {};
  try {
    const rows = await dbQuery('SELECT session_id, MAX(seq) AS ms FROM session_message GROUP BY session_id');
    for (const r of rows) state[r.session_id] = { msgSeq: Number(r.ms || 0), partTime: 0 };
    const prows = await dbQuery("SELECT session_id, MAX(time_created) AS mp FROM session_part WHERE type='text' GROUP BY session_id");
    for (const r of prows) { if (!state[r.session_id]) state[r.session_id] = { msgSeq: 0, partTime: 0 }; state[r.session_id].partTime = Number(r.mp || 0); }
  } catch {}
  return state;
}
function appendEvent(ev) {
  ensureOut();
  const p = join(OUT, 'events.jsonl');
  try { if (existsSync(p) && statSync(p).size > 5 * 1024 * 1024) renameSync(p, p + '.1'); } catch {}
  appendFileSync(p, JSON.stringify(ev) + '\n');
}
async function collectNewEvents(state) {
  const events = [];
  try {
    const rows = await dbQuery('SELECT session_id, seq, time_created, data FROM session_message WHERE type=\'user\' ORDER BY seq DESC LIMIT 60');
    for (const r of rows.reverse()) {
      const st = state[r.session_id] || (state[r.session_id] = { msgSeq: 0, partTime: 0 });
      if (Number(r.seq) > st.msgSeq) {
        if (st.msgSeq > 0) { try { const t = JSON.parse(r.data)?.text || ''; if (t) events.push({ ts: iso(r.time_created), kind: 'opencode-user', sessionId: r.session_id, text: clip(t, 300) }); } catch {} }
        st.msgSeq = Number(r.seq);
      }
    }
    const prows = await dbQuery("SELECT session_id, time_created, data FROM session_part WHERE type='text' ORDER BY time_created DESC LIMIT 60");
    for (const r of prows.reverse()) {
      const st = state[r.session_id] || (state[r.session_id] = { msgSeq: 0, partTime: 0 });
      const tc = Number(r.time_created || 0);
      if (tc > st.partTime) {
        if (st.partTime > 0) { try { const t = JSON.parse(r.data)?.text || ''; if (t) events.push({ ts: iso(tc), kind: 'opencode-assistant', sessionId: r.session_id, text: clip(t, 300) }); } catch {} }
        st.partTime = tc;
      }
    }
  } catch {}
  return events;
}
async function watchLoop(intervalMs) {
  ensureOut();
  writeFileSync(join(OUT, 'watch.pid'), String(process.pid));
  let state = {}, prevInstalls = null;
  try { const prev = JSON.parse(readFileSync(join(OUT, 'state.json'), 'utf8')); state = prev?.sessions || {}; prevInstalls = prev?.installsNames || null; } catch {}
  if (!Object.keys(state).length) state = await sessionSeqState();
  if (!prevInstalls) { try { prevInstalls = installNames(); } catch {} }
  let lastProcSig = '';
  const stop = () => { try { writeFileSync(join(OUT, 'state.json'), JSON.stringify({ sessions: state, installsNames: prevInstalls, updatedAt: new Date().toISOString() }, null, 2)); } catch {} process.exit(0); };
  const writeSnapshotTmp = () => {};
  process.on('SIGINT', stop); process.on('SIGTERM', stop);
  const snap0 = await buildSnapshot(); writeSnapshot(snap0);
  appendEvent({ ts: new Date().toISOString(), kind: 'watch-started', pid: process.pid, intervalMs });
  lastProcSig = snap0.terminalApps.map(p => p.pid + ':' + p.comm).sort().join(',');
  for (;;) {
    await new Promise(r => setTimeout(r, intervalMs));
    try {
      const evs = await collectNewEvents(state);
      try {
        const names = installNames();
        const d = installDiff(prevInstalls, names);
        if (d.length) { const ev = { ts: new Date().toISOString(), kind: 'installs-changed', text: clip(d.join(' | '), 600) }; appendEvent(ev); evs.push(ev); }
        prevInstalls = names;
      } catch {}
      for (const e of evs) if (e.kind !== 'installs-changed') appendEvent(e);
      const snap = await buildSnapshot();
      const sig = snap.terminalApps.map(p => p.pid + ':' + p.comm).sort().join(',');
      if (sig !== lastProcSig) { appendEvent({ ts: new Date().toISOString(), kind: 'terminal-apps-changed', text: clip(sig, 400) }); lastProcSig = sig; }
      if (evs.length || sig) writeSnapshot(snap);
      try { writeFileSync(join(OUT, 'state.json'), JSON.stringify({ sessions: state, installsNames: prevInstalls, updatedAt: new Date().toISOString() }, null, 2)); } catch {}
    } catch {}
  }
}

// ---------- kill (guarded) ----------
function procComm(pid) {
  try {
    if (process.platform === 'win32') {
      const out = run('powershell.exe', ['-NoProfile', '-Command', `(Get-Process -Id ${pid} -ErrorAction Stop).ProcessName`], { timeout: 10000 });
      return out.trim();
    }
    return run('/bin/ps', ['-p', String(pid), '-o', 'comm=']).trim();
  } catch { return ''; }
}
function doKill(args) {
  const pid = Number(args[0]);
  const confirm = args.includes('--confirm');
  const sigArg = (args.find(a => a.startsWith('--signal=')) || '--signal=TERM').split('=')[1].toUpperCase();
  const signal = sigArg === 'KILL' ? 'SIGKILL' : 'SIGTERM';
  if (!Number.isInteger(pid) || pid <= 1) return { ok: false, error: 'kill needs an exact pid > 1 (get it from `apps` first).' };
  const comm = procComm(pid);
  if (!comm) return { ok: false, error: `pid ${pid} not found / not readable — nothing killed.` };
  const base = basename(comm).replace(/\..*$/, '').toLowerCase();
  const commBase = basename(comm).toLowerCase();
  if ([...BLOCKED_KILL].some(b => b.toLowerCase() === base || b.toLowerCase() === commBase)) return { ok: false, error: `refusing to kill protected system process ${comm} (pid ${pid}).` };
  if (pid === process.pid) return { ok: false, error: 'refusing to kill the shoulder watcher itself (use `stop` for the watch loop).' }
  if (/nova-powers\.mjs|nova-shoulder/.test(comm) || /launchd/.test(comm)) return { ok: false, error: `refusing to kill Sister/watcher process ${comm} (pid ${pid}).` };
  if (!confirm) return { ok: false, dryRun: true, pid, comm, signal, note: 'Dry run only. Re-run with --confirm after the owner approves this exact kill.' };
  try { process.kill(pid, signal); } catch (e) { return { ok: false, pid, comm, error: e?.message || String(e) }; }
  // verify gone (TERM can take a moment; a zombie (state Z) counts as gone —
  // kill(pid,0) still succeeds on zombies until the parent reaps them)
  let gone = false;
  const procGone = (p) => {
    try { process.kill(p, 0); } catch { return true; }
    try {
      if (process.platform !== 'win32') {
        const st = run('/bin/ps', ['-p', String(p), '-o', 'state=']).trim();
        if (!st || st.startsWith('Z')) return true;
      }
    } catch { return true; }
    return false;
  };
  for (let i = 0; i < 15 && !gone; i++) {
    if (procGone(pid)) { gone = true; break; }
    Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 200);
  }
  ensureOut(); appendEvent({ ts: new Date().toISOString(), kind: 'kill', pid, comm, signal, gone });
  return { ok: gone, pid, comm, signal, gone, note: gone ? `killed and verified gone: ${comm} (pid ${pid}, ${signal})` : `sent ${signal} but pid ${pid} still alive — report honestly, escalate only with a new owner-approved --signal=KILL.` };
}
function stopWatch() {
  try {
    const pid = Number(readFileSync(join(OUT, 'watch.pid'), 'utf8').trim());
    if (!pid || pid === process.pid) return { ok: false, error: 'no watch.pid / self — nothing stopped.' };
    const comm = procComm(pid);
    if (!/node/.test(comm)) return { ok: false, error: `watch.pid ${pid} does not look like the node watcher (${comm || 'gone'}) — refusing.` };
    process.kill(pid, 'SIGTERM');
    return { ok: true, stoppedPid: pid, note: 'watch loop sent SIGTERM (it writes final state on exit).' };
  } catch (e) { return { ok: false, error: e?.message || String(e) }; }
}

// ---------- modes ----------
const mode = (process.argv[2] || 'snapshot').toLowerCase();
const rest = process.argv.slice(3);
try {
  if (mode === 'snapshot') {
    const snap = await buildSnapshot(); writeSnapshot(snap);
    console.log(renderMd(snap));
  } else if (mode === 'latest') {
    const p = join(OUT, 'latest.md');
    if (existsSync(p)) console.log(readFileSync(p, 'utf8'));
    else { const snap = await buildSnapshot(); writeSnapshot(snap); console.log(renderMd(snap)); }
  } else if (mode === 'status') {
    let pid = null, alive = false;
    try { pid = Number(readFileSync(join(OUT, 'watch.pid'), 'utf8').trim()); process.kill(pid, 0); alive = true; } catch {}
    let snap = null; try { snap = JSON.parse(readFileSync(join(OUT, 'snapshot.json'), 'utf8')); } catch {}
    console.log(JSON.stringify({ ok: true, out: OUT, db: DBPATH, dbExists: existsSync(DBPATH), watchPid: pid, watchAlive: alive, lastSnapshotAt: snap?.generatedAt || null, opencodeSessions: snap?.opencode?.sessions?.length ?? null, terminalApps: snap?.terminalApps?.length ?? null }, null, 2));
  } else if (mode === 'apps') {
    const procs = processList();
    const terms = terminalApps(procs);
    const mine = procs.filter(p => /nova|opencode|hermes|mcp|stream-server|fancy-server/i.test(p.comm || ''));
    console.log(JSON.stringify({ ok: true, generatedAt: new Date().toISOString(), allProcesses: procs.length, terminalApps: terms, sisterRelated: mine, launchServices: launchServices() }, null, 2));
  } else if (mode === 'note') {
    const text = rest.join(' ').trim();
    if (!text) { console.log(JSON.stringify({ ok: false, error: 'note needs text.' })); process.exit(2); }
    ensureOut();
    const p = join(OUT, 'nova-notes.md');
    const head = existsSync(p) ? '' : '# Sister notes for other apps / owner (shoulder watch)\n\n';
    appendFileSync(p, `${head}- ${new Date().toISOString()} — ${redact(text)}\n`);
    console.log(JSON.stringify({ ok: true, wrote: p, note: text.slice(0, 200) }));
  } else if (mode === 'notes') {
    const p = join(OUT, 'nova-notes.md');
    console.log(existsSync(p) ? readFileSync(p, 'utf8') : '(no shoulder notes yet — Sister: `note <text>` to leave one)');
  } else if (mode === 'shot') {
    ensureOut();
    if (process.platform !== 'darwin') { console.log(JSON.stringify({ ok: false, error: 'shot (screencapture) is macOS-only here; on Windows use the computer tool screenshot action.' })); process.exit(2); }
    const out = join(OUT, `screen-${new Date().toISOString().replace(/[:.]/g, '-')}.png`);
    try {
      run('/usr/sbin/screencapture', ['-x', out], { timeout: 20000 });
      const sz = existsSync(out) ? statSync(out).size : 0;
      console.log(JSON.stringify({ ok: sz > 0, path: out, bytes: sz, note: sz > 0 ? 'Screenshot captured (local only, never commit). Screen Recording permission may still make it blank — check size/content before claiming you saw the screen.' : 'screencapture produced nothing — likely Screen Recording permission denied for this process.' }));
    } catch (e) { console.log(JSON.stringify({ ok: false, error: clip(e?.message || e, 300), note: 'Best-effort only; transcript snapshot is the reliable shoulder view.' })); }
  } else if (mode === 'installs') {
    const inv = installsInventory();
    ensureOut();
    try { writeFileSync(join(OUT, 'installs.json'), JSON.stringify(inv, null, 2)); } catch {}
    console.log(JSON.stringify({ ok: true, ...inv }, null, 2));
  } else if (mode === 'kill') {
    console.log(JSON.stringify(doKill(rest), null, 2));
  } else if (mode === 'stop') {
    console.log(JSON.stringify(stopWatch(), null, 2));
  } else if (mode === 'watch') {
    const ivArg = (rest.find(a => a.startsWith('--interval=')) || '').split('=')[1];
    const interval = Math.max(1000, Number(process.env.NOVA_SHOULDER_INTERVAL_MS || ivArg || 4000));
    await watchLoop(interval);
  } else {
    console.error('Usage: nova-shoulder.mjs snapshot|latest|status|apps|note <text>|notes|shot|kill <pid> --confirm [--signal=TERM]|stop|watch [--interval=ms]');
    process.exit(2);
  }
} catch (e) {
  console.error(JSON.stringify({ ok: false, mode, error: clip(e?.message || e, 500) }));
  process.exit(1);
}
