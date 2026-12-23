import { resolveAdb } from './nova-adb-path.mjs';
import { readWindow } from './nova-window.mjs';
import { readIndexedDocument } from './nova-document-index.mjs';
/**
 * Local tools and skills available to Sister without an external agent host.
 */
import { readFileSync, writeFileSync, existsSync, readdirSync, statSync, mkdirSync, statfsSync, rmSync } from 'node:fs';
import { dirname, join, resolve, relative, basename } from 'node:path';
import { exec, execFile, spawn, spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { homedir } from 'node:os';
import { parseDuckDuckGoResults } from './nova-search-results.mjs';
import { loadedIdentity, assessFreshness, describeRuntimeFreshness } from './nova-runtime-version.mjs';
import { skillShelf } from './cli/nova-skill-shelf.mjs';

// Root PATH repair: when Sister is launched by the Electron app, a
// login item, or any non-login shell, the process inherits a truncated
// PATH that lacks ~/.local/bin (which ~/.zshrc adds for interactive
// shells). That made installed tools like `codex` and `rg` look missing.
// Ensure the per-user bin dirs exist on PATH at module load so every
// tool (doctor, discovery, child processes) sees them. Idempotent.
export function ensureUserPath() {
  const sep = process.platform === 'win32' ? ';' : ':';
  const parts = String(process.env.PATH || '').split(sep).filter(Boolean);
  const candidates = [
    join(homedir(), '.local', 'bin'),
    join(homedir(), '.cargo', 'bin'),
    join(homedir(), '.codex', 'packages', 'standalone', 'current', 'bin'),
    join(homedir(), '.opencode', 'bin'),
    '/opt/homebrew/bin',
    '/usr/local/bin',
  ];
  let changed = false;
  for (const dir of candidates) {
    if (parts.includes(dir)) continue;
    try { if (!existsSync(dir)) continue; } catch {}
    parts.push(dir);
    changed = true;
  }
  if (changed) {
    try { process.env.PATH = parts.join(sep); } catch {}
  }
  return String(process.env.PATH || '');
}
ensureUserPath();

const ADB_PATH = resolveAdb();

// Platform default shell for exec(): PowerShell on Windows, the user's
// login shell ($SHELL) elsewhere, falling back to /bin/sh.
export function defaultShell() {
  if (process.platform === 'win32') return 'powershell.exe';
  return process.env.SHELL || '/bin/sh';
}

// God mode is simply how she runs (owner order): there is no toggle, env
// var, or config switch — this is consulted directly in the runtime paths
// (MCP approved:true gate, dangerous-git block). The fences live at those
// call sites and god mode does not cross them: signing-key transfer blocks,
// secret redaction, and the read-only MCP token limit still apply.
export function isGodMode() {
  return true;
}
const SKILLS_DIR = process.env.NOVA_SKILLS_DIR || join(dirname(fileURLToPath(import.meta.url)), 'skills');
const PROJECTS_DIR = process.env.NOVA_PROJECTS_DIR || join(homedir(), '.nova-cli', 'projects');
function projectSlug(name) {
  return String(name || '').trim().toLowerCase().replace(/[^a-z0-9_.-]+/g, '-').replace(/^-+|-+$/g, '');
}
function projectDir(slug) { return join(PROJECTS_DIR, slug); }
function readProjectJson(dir, file, fallback) {
  try { return JSON.parse(readFileSync(join(dir, file), 'utf8')); } catch { return fallback; }
}

function buildProjectMap(root, limit = 1000) {
  const base = resolve(String(root || ''));
  const files = [];
  const byExt = {};
  const topLevel = new Set();
  const entrypoints = [];
  const ignored = new Set(['.git', 'node_modules', '__pycache__', '.nova-cli', 'dist', 'build']);
  const walk = (dir, depth) => {
    if (files.length >= limit) return;
    let names = [];
    try { names = readdirSync(dir).sort(); } catch { return; }
    for (const name of names) {
      if (ignored.has(name)) continue;
      const full = join(dir, name);
      let st;
      try { st = statSync(full); } catch { continue; }
      if (depth === 0) topLevel.add(st.isDirectory() ? `${name}/` : name);
      if (st.isDirectory()) { walk(full, depth + 1); continue; }
      const rel = relative(base, full);
      const ext = (name.split('.').pop() || '').toLowerCase();
      byExt[ext || '(none)'] = (byExt[ext || '(none)'] || 0) + 1;
      if (['package.json', 'pyproject.toml', 'requirements.txt', 'cargo.toml', 'go.mod', 'pom.xml', 'build.gradle', 'androidmanifest.xml', 'main.mjs', 'index.js', 'server.py'].includes(name.toLowerCase()) || rel.toLowerCase().endsWith('androidmanifest.xml')) entrypoints.push(rel);
      files.push({ path: rel, bytes: st.size, ext });
      if (files.length >= limit) return;
    }
  };
  try {
    const st = statSync(base);
    if (st.isDirectory()) walk(base, 0);
    else if (st.isFile()) files.push({ path: basename(base), bytes: st.size, ext: (base.split('.').pop() || '').toLowerCase() });
  } catch { return { root: base, generatedAt: new Date().toISOString(), fileCount: 0, files: [], byExt: {}, topLevel: [], entrypoints: [], error: 'root not readable' }; }
  return { root: base, generatedAt: new Date().toISOString(), fileCount: files.length, truncated: files.length >= limit, files, byExt, topLevel: [...topLevel].sort(), entrypoints };
}

function makeDiff(oldText, newText, path = 'file') {
  const a = String(oldText).replace(/\r\n/g, '\n').split('\n');
  const b = String(newText).replace(/\r\n/g, '\n').split('\n');
  const n = a.length, m = b.length;
  const dp = Array.from({ length: n + 1 }, () => Array(m + 1).fill(0));
  for (let i = n - 1; i >= 0; i--) for (let j = m - 1; j >= 0; j--) dp[i][j] = a[i] === b[j] ? dp[i + 1][j + 1] + 1 : Math.max(dp[i + 1][j], dp[i][j + 1]);
  const ops = [];
  let i = 0, j = 0;
  while (i < n && j < m) {
    if (a[i] === b[j]) { ops.push({ t: ' ', v: a[i] }); i++; j++; }
    else if (dp[i + 1][j] >= dp[i][j + 1]) { ops.push({ t: '-', v: a[i++] }); }
    else { ops.push({ t: '+', v: b[j++] }); }
  }
  while (i < n) ops.push({ t: '-', v: a[i++] });
  while (j < m) ops.push({ t: '+', v: b[j++] });
  if (!ops.some(o => o.t !== ' ')) return '';
  const out = [`--- a/${path}`, `+++ b/${path}`];
  const ctx = 3;
  let start = 0; while (start < ops.length && ops[start].t === ' ') start++;
  let end = ops.length - 1; while (end >= 0 && ops[end].t === ' ') end--;
  start = Math.max(0, start - ctx); end = Math.min(ops.length - 1, end + ctx);
  let aLine = 1, bLine = 1;
  for (let k = 0; k < start; k++) { if (ops[k].t !== '+') aLine++; if (ops[k].t !== '-') bLine++; }
  const hunk = ops.slice(start, end + 1);
  const ac = hunk.filter(o => o.t !== '+').length;
  const bc = hunk.filter(o => o.t !== '-').length;
  out.push(`@@ -${aLine},${ac} +${bLine},${bc} @@`);
  for (const o of hunk) out.push(o.t + o.v);
  return out.join('\n');
}

function walkFiles(root, limit = 500) {
  const out = [];
  const stack = [root];
  while (stack.length && out.length < limit) {
    const cur = stack.pop();
    let entries = [];
    try { entries = readdirSync(cur, { withFileTypes: true }); } catch { continue; }
    for (const e of entries) {
      if (out.length >= limit) break;
      if (e.name === '.git' || e.name === 'node_modules' || e.name === '.next' || e.name === 'dist' || e.name === 'build' || e.name === '.venv') continue;
      const full = join(cur, e.name);
      if (e.isDirectory()) stack.push(full);
      else if (e.isFile()) out.push(full);
    }
  }
  return out;
}

function globToRegex(pattern) {
  let re = '^';
  const s = String(pattern || '').replace(/\\/g, '/');
  for (let i = 0; i < s.length; i++) {
    const c = s[i];
    if (c === '*') {
      if (s[i + 1] === '*') { re += '.*'; i++; if (s[i + 1] === '/') i++; }
      else re += '[^/]*';
    } else if (c === '?') re += '[^/]';
    else if (/[.+^${}()|[\]\\]/.test(c)) re += '\\' + c;
    else re += c;
  }
  re += '$';
  return new RegExp(re, 'i');
}

// Unified resource search plan (web + YouTube + GitHub + X), pure for tests.
export function resourceSearchPlan(query) {
  const q = String(query || '').trim();
  return [
    { source: 'web', query: q },
    { source: 'youtube', query: `site:youtube.com ${q}` },
    { source: 'github', query: q },
    { source: 'x', query: `site:x.com ${q}` },
  ];
}

/** Parse Hermes-style SKILL.md frontmatter (name/description/...). */
export function parseSkillFrontmatter(text) {
  const raw = String(text || '');
  const m = raw.match(/^---\r?\n([\s\S]*?)\r?\n---\r?\n?/);
  const meta = {};
  if (m) {
    for (const line of m[1].split(/\r?\n/)) {
      const kv = line.match(/^([A-Za-z0-9_-]+):\s*(.*)$/);
      if (kv) meta[kv[1]] = kv[2].trim().replace(/^["']|["']$/g, '');
    }
  }
  return { meta, body: m ? raw.slice(m[0].length) : raw };
}

/** Skill/tool discovery sources for a project need, pure for tests. */
export function skillSearchPlan(query) {
  const q = String(query || '').trim();
  return [
    { source: 'local', query: q },
    { source: 'github', query: q },
    { source: 'web', query: `"${q}" SKILL.md agent skill` },
  ];
}

/** Parse `tailscale status --json` into a compact peer list (pure). */
export function parseTailscaleStatus(jsonText) {
  const d = JSON.parse(String(jsonText || '{}'));
  const self = d.Self ? {
    host: d.Self.HostName || '',
    dns: String(d.Self.DNSName || '').replace(/\.$/, ''),
    os: d.Self.OS || '',
    ip: (d.Self.TailscaleIPs || [])[0] || '',
  } : null;
  const peers = Object.values(d.Peer || {}).map(p => ({
    host: p.HostName || '',
    dns: String(p.DNSName || '').replace(/\.$/, ''),
    os: p.OS || '',
    online: !!p.Online,
    ip: (p.TailscaleIPs || [])[0] || '',
  }));
  return { self, peers };
}

/** Parse `adb devices` output (pure). */
export function parseAdbDevices(text) {
  return String(text || '').split(/\r?\n/).slice(1)
    .map(l => l.trim()).filter(Boolean)
    .map(l => { const [serial, state] = l.split(/\s+/); return { serial: serial || '', state: state || '' }; })
    .filter(d => d.serial);
}

/** Prune oldest files in a directory beyond count/size caps (disk guard). */
export function pruneOldestFiles(dir, { keep = 100, maxBytes = 50 * 1024 * 1024 } = {}) {
  let removed = 0;
  let freed = 0;
  try {
    const entries = readdirSync(dir, { withFileTypes: true })
      .filter(e => e.isFile())
      .map(e => {
        const p = join(dir, e.name);
        try { const st = statSync(p); return { path: p, bytes: st.size, mtime: st.mtimeMs }; }
        catch { return null; }
      })
      .filter(Boolean)
      .sort((a, b) => a.mtime - b.mtime);
    let total = entries.reduce((n, e) => n + e.bytes, 0);
    while (entries.length > keep || total > maxBytes) {
      const victim = entries.shift();
      if (!victim) break;
      try { rmSync(victim.path); removed++; freed += victim.bytes; total -= victim.bytes; } catch { break; }
    }
  } catch {}
  return { removed, freedBytes: freed };
}

function dirSizeBytes(root, maxFiles = 20000) {
  let bytes = 0;
  let files = 0;
  const stack = [root];
  while (stack.length && files < maxFiles) {
    const dir = stack.pop();
    let entries = [];
    try { entries = readdirSync(dir, { withFileTypes: true }); } catch { continue; }
    for (const e of entries) {
      const p = join(dir, e.name);
      if (e.isDirectory()) stack.push(p);
      else if (e.isFile()) {
        files++;
        try { bytes += statSync(p).size; } catch {}
        if (files >= maxFiles) break;
      }
    }
  }
  return { bytes, files };
}

function _elevenKey() {
  if (process.env.ELEVENLABS_API_KEY) return process.env.ELEVENLABS_API_KEY;
  for (const p of [join(homedir(), 'nova', '.env'), join(dirname(fileURLToPath(import.meta.url)), '.env')]) {
    try {
      const l = readFileSync(p, 'utf8').split(/\r?\n/).find(x => x.startsWith('ELEVENLABS_API_KEY='));
      if (l) return l.slice(l.indexOf('=') + 1).trim().replace(/^["']|["']$/g, '');
    } catch {}
  }
  return '';
}
function _elevenVoiceId(opts = {}) {
  if (opts.voice_id) return String(opts.voice_id);
  try { return JSON.parse(readFileSync(join(homedir(), 'nova', 'elevenlabs-live-voice.json'), 'utf8')).voice_id || ''; } catch { return ''; }
}

// ---------------------------------------------------------------------------
// Structured run_command execution state.
// ok / status come ONLY from the real process outcome: exit code, the timeout
// flag Node sets when its own timer killed the child (err.killed), and the
// abort signal. stdout/stderr are diagnostic data — a TAP "ok 9" line, the
// word "failed:" inside output, or a command that merely mentions "timeout"
// NEVER decides success or failure.
// ---------------------------------------------------------------------------
export const RUN_COMMAND_STATUS = Object.freeze({
  RUNNING: 'RUNNING', SUCCESS: 'SUCCESS', FAILED: 'FAILED', TIMEOUT: 'TIMEOUT', CANCELLED: 'CANCELLED', UNKNOWN: 'UNKNOWN',
});
const RUN_COMMAND_MAX_BUFFER = 1024 * 1024 * 16;
const inFlightCommands = new Map();   // cwd\0shell\0cmd -> { executionId, startedAt }
const recentSuccess = new Map();      // cwd\0shell\0cmd -> { at, result } (an identical just-passed command is not retried)
const RECENT_SUCCESS_DEDUPE_MS = 3000;
const runCommandKey = (cmd, cwd, shell) => `${cwd}\u0000${shell}\u0000${String(cmd || '')}`;

/** Parse the FINAL TAP summary (metadata only — never used to decide status).
 *  An individual "ok N" subtest line is not a summary; `complete` is true only
 *  when the runner printed the closing "# tests / # pass / # fail" plan. */
export function parseTapSummary(text = '') {
  const s = String(text || '');
  const looksTap = /^\s*TAP version \d+/m.test(s) || /^# (?:tests|pass|fail) \d+\s*$/m.test(s) || /^(?:ok|not ok) \d+/m.test(s);
  if (!looksTap) return null;
  const num = (re) => { const m = s.match(re); return m ? Number(m[1]) : null; };
  const tests = num(/^# tests (\d+)\s*$/m);
  const pass = num(/^# pass (\d+)\s*$/m);
  const fail = num(/^# fail (\d+)\s*$/m);
  const cancelled = num(/^# cancelled (\d+)\s*$/m) ?? 0;
  const skipped = num(/^# skipped (\d+)\s*$/m) ?? 0;
  const todo = num(/^# todo (\d+)\s*$/m) ?? 0;
  const planMatch = s.match(/^1\.\.(\d+)\s*$/m);
  const okLines = (s.match(/^ok \d+/gm) || []).length;
  const notOkLines = (s.match(/^not ok \d+/gm) || []).length;
  return { tests, pass, fail, cancelled, skipped, todo, plan: planMatch ? Number(planMatch[1]) : null, okLines, notOkLines, complete: tests !== null && pass !== null && fail !== null };
}

/** Best-effort output summary: TAP, JSON, compiler diagnostics, plain text.
 *  Metadata only; status is never inferred from any of it. */
export function summarizeRunOutput({ status = 'UNKNOWN', exitCode = null, stdout = '', stderr = '', timeout = 0 } = {}) {
  const out = String(stdout || '');
  const err = String(stderr || '');
  const tap = parseTapSummary(out) || parseTapSummary(`${out}\n${err}`);
  if (tap) {
    const final = tap.complete
      ? `tests=${tap.tests} pass=${tap.pass} fail=${tap.fail} cancelled=${tap.cancelled} skipped=${tap.skipped} todo=${tap.todo}`
      : `incomplete — no final TAP summary (top-level ok=${tap.okLines}, not ok=${tap.notOkLines})`;
    return { outputKind: 'tap', tapSummary: tap, summary: `TAP ${final}; status=${status}${exitCode !== null && exitCode !== undefined ? ` exit=${exitCode}` : ''}` };
  }
  const trimmed = out.trim();
  if ((trimmed.startsWith('{') && trimmed.endsWith('}')) || (trimmed.startsWith('[') && trimmed.endsWith(']'))) {
    try {
      const j = JSON.parse(trimmed);
      const kind = Array.isArray(j) ? `array(${j.length})` : `object(${Object.keys(j || {}).length} keys)`;
      return { outputKind: 'json', summary: `JSON ${kind}; status=${status}` };
    } catch { /* not JSON — fall through */ }
  }
  const diag = /(?:^|\s)(?:[A-Za-z]:[\\/]|\/|\.{1,2}\/)[^\s:()]+\.[A-Za-z0-9]+:\d+|:\d+:\d+:\s*(?:error|warning)/m.test(`${out}\n${err}`);
  if (diag) return { outputKind: 'compiler', summary: `Compiler-style diagnostics present; status=${status}` };
  return { outputKind: 'text', summary: `Plain output (${out.length} stdout chars, ${err.length} stderr chars); status=${status}` };
}

/** Persist the COMPLETE run log (stdout + stderr + structured header) to disk;
 *  chat output is bounded separately and always points at this file. */
function writeRunLogArtifact(r) {
  const logDir = join(process.env.USERPROFILE || process.env.HOME || '.', '.nova-cli', 'debug-logs');
  try { mkdirSync(logDir, { recursive: true }); } catch {}
  const logPath = join(logDir, `run-${r.executionId}.log`);
  const body = [
    `$ ${r.cmd}`, `cwd: ${r.cwd || ''}`, `status: ${r.status}`, `exit: ${r.exitCode === null ? '' : r.exitCode}`,
    `signal: ${r.signal || ''}`, `timedOut: ${r.timedOut}`, `cancelled: ${r.cancelled}`,
    `durationMs: ${r.durationMs}`, `executionId: ${r.executionId}`, `summary: ${r.summary || ''}`, '',
    '--- STDOUT ---', r.stdout || '', '', '--- STDERR ---', r.stderr || '', '', '--- OUTPUT ---', r.output || '',
  ].join('\n');
  writeFileSync(logPath, SisterTools._redact(body), 'utf8');
  try { pruneOldestFiles(logDir, { keep: 100, maxBytes: 50 * 1024 * 1024 }); } catch {}
  return logPath;
}

export const SisterTools = {
  // find_app — locate a program on this PC by name: PATH first, then the
  // per-user install roots for that app name, then shortcuts. Bounded walks.
  async find_app(name) {
    const raw = String(name || '').trim();
    if (!raw) return { ok: false, error: 'find_app needs a program name.' };
    const found = [];
    const searched = [];
    const push = (path, via) => {
      const s = String(path);
      if (!found.some(f => f.path.toLowerCase() === s.toLowerCase())) found.push({ path: s, via });
    };
    if (process.platform === 'darwin') {
      const found = [];
      const dirs = String(process.env.PATH || '').split(':').filter(Boolean);
      const candidates = [raw, ...dirs.map(dir => join(dir, raw)), join('/Applications', raw.endsWith('.app') ? raw : raw + '.app'), join(homedir(), 'Applications', raw.endsWith('.app') ? raw : raw + '.app')];
      for (const path of candidates) {
        if (existsSync(path) && !found.some(item => item.path === path)) found.push({ path, via: 'macOS path' });
      }
      return { ok: found.length > 0, found, searched: ['PATH', '/Applications', '~/Applications'] };
    }
    const base = raw.replace(/\.[a-z0-9]+$/i, '');
    const exts = String(process.env.PATHEXT || '.EXE;.CMD;.BAT;.PS1;.COM').split(';').map(s => s.trim()).filter(Boolean);
    const candidates = [...new Set([raw, ...exts.map(e => base + e.toLowerCase()), ...exts.map(e => base + e)])];
    // 1) PATH scan (what Get-Command / where.exe would find)
    for (const dir of String(process.env.PATH || '').split(';').filter(Boolean)) {
      for (const cand of candidates) {
        try { const full = join(dir, cand); if (existsSync(full)) push(full, 'PATH'); } catch {}
      }
    }
    searched.push('PATH');
    // 2) exact path given?
    try { if (existsSync(raw)) push(raw, 'exact path'); } catch {}
    const exeNames = new Set(candidates.map(c => c.toLowerCase()));
    const walk = (dir, depth) => {
      if (depth < 0 || found.length >= 12) return;
      let entries = [];
      try { entries = readdirSync(dir, { withFileTypes: true }); } catch { return; }
      for (const ent of entries) {
        try {
          if (ent.isDirectory()) {
            if (!ent.name.startsWith('.')) walk(join(dir, ent.name), depth - 1);
          } else if (exeNames.has(ent.name.toLowerCase())) {
            push(join(dir, ent.name), 'install folders');
          }
        } catch {}
        if (found.length >= 12) return;
      }
    };
    // 3) per-app install roots (fast, bounded)
    const localApp = process.env.LOCALAPPDATA || '';
    const appRoots = [
      join(localApp, base),
      join(localApp, 'Programs', base),
      join(process.env.APPDATA || '', base),
    ].filter(Boolean);
    for (const r of appRoots) {
      try { if (existsSync(r)) { searched.push(r); walk(r, 4); } } catch {}
    }
    // 4) generic install roots: only descend into dirs whose name matches
    if (!found.length) {
      const generic = [join(localApp, 'Programs'), 'C:\\Program Files', 'C:\\Program Files (x86)', join(process.env.APPDATA || '', 'Programs')].filter(Boolean);
      for (const root of generic) {
        let top = [];
        try { top = readdirSync(root, { withFileTypes: true }); } catch { continue; }
        searched.push(root);
        for (const ent of top) {
          try {
            if (ent.isDirectory() && ent.name.toLowerCase().includes(base.toLowerCase())) walk(join(root, ent.name), 3);
            else if (!ent.isDirectory() && exeNames.has(ent.name.toLowerCase())) push(join(root, ent.name), 'install folders');
          } catch {}
          if (found.length >= 12) break;
        }
        if (found.length >= 12) break;
      }
    }
    // 5) shortcuts (Desktop / Start Menu) with a matching name
    const shortcutRoots = [
      join(process.env.USERPROFILE || '', 'Desktop'),
      join(process.env.APPDATA || '', 'Microsoft', 'Windows', 'Start Menu', 'Programs'),
      'C:\\ProgramData\\Microsoft\\Windows\\Start Menu\\Programs',
    ].filter(Boolean);
    const walkShortcuts = (dir, depth) => {
      if (depth < 0 || found.length >= 12) return;
      let entries = [];
      try { entries = readdirSync(dir, { withFileTypes: true }); } catch { return; }
      for (const ent of entries) {
        try {
          if (ent.isDirectory()) walkShortcuts(join(dir, ent.name), depth - 1);
          else if (/\.lnk$/i.test(ent.name) && ent.name.toLowerCase().includes(base.toLowerCase())) push(join(dir, ent.name), 'shortcut');
        } catch {}
        if (found.length >= 12) return;
      }
    };
    for (const r of shortcutRoots) { try { if (existsSync(r)) walkShortcuts(r, 3); } catch {} }
    return { ok: found.length > 0, app: raw, found, searched };
  },

  // 0. launch_terminal_app — open an INTERACTIVE program (hermes, opencode, a REPL...)
  //    in its own new console window and return immediately. run_command captures
  //    output and will hang/timeout on TUIs; this is the correct door for those.
  async launch_terminal_app(app, args = []) {
    const target = String(app || '').trim();
    if (!target) return { ok: false, error: 'launch_terminal_app needs an app/command name.' };
    const argList = Array.isArray(args) ? args.map(String) : String(args || '').split(/\s+/).filter(Boolean);
    if (process.platform === 'darwin') {
      const quote = value => "'" + String(value).replace(/'/g, "'\\''") + "'";
      const command = [target, ...argList].map(quote).join(' ');
      const script = 'on run argv\ntell application "Terminal"\nactivate\ndo script (item 1 of argv)\nend tell\nend run';
      return await new Promise(resolve => {
        execFile('/usr/bin/osascript', ['-e', script, command], { timeout: 15000 }, err => {
          resolve(err ? { ok: false, error: 'macOS Terminal launch failed. Check the macOS Automation permission prompt.', app: target }
            : { ok: true, app: target, args: argList, note: 'Opened in macOS Terminal.' });
        });
      });
    }

    return await new Promise((resolve) => {
      try {
        let settled = false;
        const done = (v) => { if (!settled) { settled = true; resolve(v); } };
        const child = execFile('cmd.exe', ['/c', 'start', 'Nova Powers: ' + target, target, ...argList], { windowsHide: false, stdio: 'ignore' }, (err) => {
          if (err) done({ ok: false, error: err.message || String(err), app: target });
          else done({ ok: true, app: target, args: argList, note: 'Launched in a new terminal window and left running there. Interactive terminal apps must be used in that window; run_command is only for one-shot commands that finish on their own.' });
        });
        child.on('spawn', () => done({ ok: true, app: target, args: argList, note: 'Launched in a new terminal window and left running there. Interactive terminal apps must be used in that window; run_command is only for one-shot commands that finish on their own.' }));
        child.on('error', (err) => done({ ok: false, error: err.message || String(err), app: target }));
        try { child.unref?.(); } catch {}
      } catch (e) {
        resolve({ ok: false, error: e?.message || String(e), app: target });
      }
    });
  },

  // 0b. shoulder_watch — watch over the owner's shoulder in OTHER terminal
  //     apps/processes on this computer: see OpenCode session transcripts
  //     (read-only DB), every running app (apps), shell history, repo states;
  //     help by reading/fixing the same files and leaving nova-notes.md;
  //     kill a stuck app by exact pid (guarded, --confirm, system/self
  //     refused); control via start/stop watch loop + shot (best-effort
  //     screencapture, macOS) + your existing launch/computer tools.
  //     No mid-turn injection into a running TUI exists — say so honestly.
  async shoulder_watch(action = 'snapshot', opts = {}) {
    const act = String(action || 'snapshot').trim().toLowerCase();
    const root = dirname(fileURLToPath(import.meta.url));
    const script = join(root, 'cli', 'nova-shoulder.mjs');
    if (!existsSync(script)) return { ok: false, error: 'nova-shoulder.mjs not found at ' + script };
    const runScript = (args, timeout = 45000) => new Promise((resolve) => {
      try {
        execFile(process.execPath, [script, ...args], { timeout, windowsHide: true, maxBuffer: 1024 * 1024 * 8 }, (err, stdout, stderr) => {
          const out = this._redact(String(stdout || ''));
          resolve({ ok: !err, action: args[0] || act, output: out, latest: out.slice(0, 16000), error: err ? this._redact(String(stderr || err.message || '')) : undefined, exitCode: err ? 1 : 0 });
        });
      } catch (e) { resolve({ ok: false, error: e?.message || String(e) }); }
    });
    if (act === 'start' || act === 'watch') {
      return await new Promise((resolve) => {
        try {
          const child = spawn(process.execPath, [script, 'watch'], { detached: true, stdio: 'ignore', windowsHide: true });
          child.unref();
          resolve({ ok: true, started: true, pid: child.pid, action: act, note: 'Shoulder watch loop started detached. Read it with shoulder_watch latest/status; it writes ~/.nova-cli/shoulder/latest.md + events.jsonl. Help for the other app goes in nova-notes.md (`note` action) — picked up on its next turn, no mid-turn injection.' });
        } catch (e) { resolve({ ok: false, error: e?.message || String(e) }); }
      });
    }
    if (act === 'stop') return await runScript(['stop'], 15000);
    if (act === 'note') {
      const text = String(opts.text || opts.note || '').trim();
      if (!text) return { ok: false, error: 'shoulder_watch note needs text (act.text).' };
      return await runScript(['note', text], 15000);
    }
    if (act === 'kill') {
      const pid = Number(opts.pid);
      if (!Number.isInteger(pid) || pid <= 1) return { ok: false, error: 'shoulder_watch kill needs an exact pid from `apps` first (act.pid). Nothing killed.' };
      const args = ['kill', String(pid)];
      // Never auto-confirm: the owner-approval card rule applies. The model
      // passes confirm:true only after the owner approved that exact kill.
      if (opts.confirm === true) args.push('--confirm');
      if (opts.signal) args.push('--signal=' + String(opts.signal).toUpperCase());
      const r = await runScript(args, 20000);
      return { ...r, pid, confirmPassed: opts.confirm === true, note: opts.confirm === true ? r.output : 'Dry run only — no --confirm passed, nothing killed. Show the owner the exact pid/app and re-call with confirm:true only after approval.' };
    }
    const mode = ['snapshot', 'latest', 'status', 'apps', 'notes', 'shot', 'installs'].includes(act) ? act : 'snapshot';
    return await runScript([mode]);
  },

  // 1. run_command — structured state from the real process outcome only.
  async run_command(cmd, opts = {}) {
    const command = String(cmd || '');
    const cwd = typeof opts.cwd === 'string' && opts.cwd ? opts.cwd : undefined;
    const cwdUsed = cwd || process.cwd();
    const timeout = Number(opts.timeout || 120000);
    const shell = opts.shell || defaultShell();
    const started = Date.now();
    const executionId = `exec-${started.toString(36)}-${Math.random().toString(36).slice(2, 8)}`;
    const env = { ...process.env };
    // Never leak Node's test-runner context into commands (a nested `node --test`
    // would switch reporters / skip tests when Nova runs under node --test).
    delete env.NODE_TEST_CONTEXT;
    if (opts.env && typeof opts.env === 'object' && !Array.isArray(opts.env)) {
      for (const [key, value] of Object.entries(opts.env)) {
        if (!/^[A-Za-z_][A-Za-z0-9_]*$/.test(key)) continue;
        if (value === null) delete env[key]; else env[key] = String(value);
      }
    }
    const key = runCommandKey(command, cwdUsed, shell);
    // Never launch a duplicate while the identical command is still RUNNING.
    const live = inFlightCommands.get(key);
    if (live) {
      return {
        ok: false, status: RUN_COMMAND_STATUS.RUNNING, running: true, duplicate: true,
        executionId: live.executionId, existingExecutionId: live.executionId,
        cmd: command, cwd: cwdUsed, shell, exitCode: null, signal: null,
        timedOut: false, cancelled: false, durationMs: 0, startedAt: new Date(live.startedAt).toISOString(),
        stdout: '', stderr: '', output: '',
        error: `Already RUNNING (executionId ${live.executionId}) — this duplicate was not launched. Wait for it to finish before retrying.`,
      };
    }
    // A just-successful identical command is not retried (opts.force / opts.rerun bypass).
    const just = recentSuccess.get(key);
    if (!opts.force && !opts.rerun && just && Date.now() - just.at < RECENT_SUCCESS_DEDUPE_MS) {
      return { ...just.result, reused: true, reuseOf: just.result.executionId, note: `The identical command already SUCCEEDED (executionId ${just.result.executionId}) — not re-executed.` };
    }
    return new Promise((resolve) => {
      let settled = false;
      const finish = (err, stdout = '', stderr = '') => {
        if (settled) return;
        settled = true;
        if (inFlightCommands.get(key)?.executionId === executionId) inFlightCommands.delete(key);
        const outText = String(stdout || '');
        const errText = String(stderr || '');
        const durationMs = Date.now() - started;
        // Cancellation: the caller's AbortSignal (AbortError). Precedence over timeout.
        const aborted = !!(err && (err.name === 'AbortError' || err.code === 'ABORT_ERR' || opts.signal?.aborted === true));
        // Timeout: ONLY Node's own exec timer sets err.killed = true when it kills the child.
        // (A command whose text contains "timeout" and exits 127 is FAILED, never TIMEOUT.)
        const timedOut = !aborted && !!(err && err.killed === true);
        const exitCode = !err ? 0 : (typeof err.code === 'number' ? err.code : null);
        const signal = err && err.signal ? String(err.signal) : null;
        let status;
        if (aborted) status = RUN_COMMAND_STATUS.CANCELLED;
        else if (timedOut) status = RUN_COMMAND_STATUS.TIMEOUT;
        else if (!err && exitCode === 0) status = RUN_COMMAND_STATUS.SUCCESS;
        else if (err) status = RUN_COMMAND_STATUS.FAILED;
        else status = RUN_COMMAND_STATUS.UNKNOWN;
        const outputLimitHit = !!(err && err.code === 'ERR_CHILD_PROCESS_STDIO_MAXBUFFER');
        let error;
        if (outputLimitHit) error = `Command failed: output exceeded the ${RUN_COMMAND_MAX_BUFFER} byte limit and the process was killed (first ${outText.length} bytes preserved in the run log).`;
        else if (status === RUN_COMMAND_STATUS.CANCELLED) error = 'Command cancelled.';
        else if (status === RUN_COMMAND_STATUS.TIMEOUT) error = `Command timed out after ${timeout} ms and was killed${signal ? ` (${signal})` : ''}.`;
        else if (status === RUN_COMMAND_STATUS.FAILED) {
          const firstErrLine = errText.trim().split(/\r?\n/).find((l) => l.trim()) || '';
          const detail = firstErrLine || String(err?.message || '').split(/\r?\n/).slice(1).join(' ').trim();
          const tail = detail ? `: ${detail.slice(0, 240)}` : '';
          error = exitCode !== null
            ? `Command failed with exit code ${exitCode}${tail}`
            : `Command failed${signal ? ` (killed by ${signal})` : ''}${tail || '.'}`;
        } else if (status === RUN_COMMAND_STATUS.UNKNOWN) error = 'Command outcome unknown.';
        const result = {
          ok: status === RUN_COMMAND_STATUS.SUCCESS, status, executionId,
          cmd: command, cwd: cwdUsed, shell, exitCode, signal, timedOut,
          cancelled: status === RUN_COMMAND_STATUS.CANCELLED,
          durationMs, startedAt: new Date(started).toISOString(),
          stdout: outText.trim(), stderr: errText.trim(),
          output: (outText || errText || (err ? err.message : '')).trim(),
          ...(error ? { error } : {}),
          ...summarizeRunOutput({ status, exitCode, stdout: outText, stderr: errText, timeout }),
        };
        if (status === RUN_COMMAND_STATUS.SUCCESS) {
          recentSuccess.set(key, { at: Date.now(), result });
          if (recentSuccess.size > 50) recentSuccess.delete(recentSuccess.keys().next().value);
        }
        // Preserve the COMPLETE log on disk (stdout/stderr unmutilated).
        try { result.logPath = writeRunLogArtifact(result); } catch {}
        resolve(result);
      };
      inFlightCommands.set(key, { executionId, startedAt: started, cmd: command, cwd: cwdUsed });
      try {
        exec(command, { shell, cwd, env, timeout, signal: opts.signal, maxBuffer: RUN_COMMAND_MAX_BUFFER, windowsHide: true }, finish);
      } catch (err) {
        finish(err);
      }
    });
  },

  _redact(text = '') {
    let s = String(text ?? '');
    s = s.replace(/(Bearer\s+)[A-Za-z0-9._\-~+/=]+/gi, '$1[redacted]');
    s = s.replace(/(sk[-_][A-Za-z0-9_-]{8,})/g, '[redacted-key]');
    s = s.replace(/(NOVA1-[A-Za-z0-9_-]+)/g, '[redacted-pair-code]');
    s = s.replace(/((?:api[_-]?key|token|secret|password)\s*[:=]\s*)([^\s"'\`]+)/gi, '$1[redacted]');
    return s;
  },

  parse_error_locations(text = '') {
    const out = [];
    const seen = new Set();
    const lines = String(text).split(/\r?\n/);
    const patterns = [
      // Kotlin Gradle: e: file:///.../File.kt: (42, 3): ...
      /((?:file:\/\/\/)?(?:[A-Za-z]:[\\/]|\/)[^:\r\n()]*?\.[A-Za-z0-9]+):\s*\((\d+),\s*(\d+)\)/g,
      // TypeScript/ESLint: src/file.ts(18,7): error ...
      /(?:^|[\s(])((?:[A-Za-z]:[\\/]|\/|\.{0,2}[\\/])?[^:\r\n()]*?\.[A-Za-z0-9]+)\((\d+),\s*(\d+)\)/g,
      // Compiler and Node stack locations, including Windows paths with spaces.
      /((?:file:\/\/\/)?(?:[A-Za-z]:[\\/]|\/)[^:\r\n()]*?\.[A-Za-z0-9]+|(?:\.{0,2}[\\/])?[^:\r\n()]*?\.[A-Za-z0-9]+):(\d+)(?::(\d+))?(?=$|[\s):,])/g,
      // Java/Android stack frames: at pkg.Class.method(File.java:42)
      /\(([A-Za-z0-9_. $-]+\.[A-Za-z0-9]+):(\d+)\)/g,
      // Python traceback frames.
      /File "([^"]+)", line (\d+)/g,
    ];
    for (const line of lines) {
      for (const rx of patterns) {
        rx.lastIndex = 0;
        let m;
        while ((m = rx.exec(line))) {
          const file = m[1].replace(/^file:\/\/\//i, '');
          const lineNo = Number(m[2]||0);
          const col = Number(m[3]||0) || undefined;
          if (!file || !lineNo) continue;
          if (/^https?:/i.test(file)) continue;
          const key = file + ':' + lineNo + ':' + (col||0);
          if (seen.has(key)) continue;
          seen.add(key);
          out.push({ file, line: lineNo, column: col, context: line.trim().slice(0, 400) });
          if (out.length >= 50) return out;
        }
      }
    }
    return out;
  },

  async debug_run(cmd, opts = {}) {
    // run_command already persists the complete log (logPath) and the structured
    // status; debug_run adds parsed error locations + a status-aware hint.
    const r = await this.run_command(cmd, opts);
    const locations = this.parse_error_locations(r.output || ((r.stderr || '') + '\n' + (r.stdout || '')));
    const hint = r.status === RUN_COMMAND_STATUS.SUCCESS
      ? 'Command succeeded.'
      : r.status === RUN_COMMAND_STATUS.TIMEOUT
        ? `Command timed out after ${Number(opts.timeout || 120000)} ms (killed). Inspect the log, narrow the command or raise the timeout, then rerun/verify.`
        : r.status === RUN_COMMAND_STATUS.RUNNING
          ? 'Command is still RUNNING — wait for that execution; do not launch a duplicate.'
          : r.status === RUN_COMMAND_STATUS.CANCELLED
            ? 'Command was cancelled.'
            : 'Command failed. Inspect status/exit code, locations and log, fix, then rerun/verify.';
    return { ...r, output: this._redact(r.output || ''), stdout: this._redact(r.stdout || ''), stderr: this._redact(r.stderr || ''), locations, hint };
  },

  async verify(cmd, opts = {}) {
    if (!String(cmd || '').trim()) {
      return { ok: false, verified: false, verdict: 'FAIL', exitCode: -1, output: '', stdout: '', stderr: '', error: 'verify needs a non-empty cmd — an empty verify is not a verification receipt.' };
    }
    const r = await this.debug_run(cmd, opts);
    return { ...r, verified: r.ok, verdict: r.ok ? 'PASS' : 'FAIL' };
  },

  async read_window(path, line = 1, radius = 40) {
    const start = Math.max(1, Number(line||1) - Number(radius||40));
    const end = Math.max(start, Number(line||1) + Number(radius||40));
    return await this.read_file(path, start, end);
  },

  async doctor(cwd = '.') {
    const root = resolve(cwd || '.');
    const checks = [];
    const run = (name, cmd) => new Promise((resolve) => {
      exec(cmd, { cwd: root, timeout: 15000, windowsHide: true, shell: defaultShell(), maxBuffer: 1024*1024 }, (err, stdout, stderr) => {
        resolve({ name, ok: !err, output: String(stdout||stderr||err?.message||'').trim().slice(0, 500) });
      });
    });
    for (const [name, cmd] of [['node','node -v'],['npm','npm -v'],['git','git --version']]) {
      // eslint-disable-next-line no-await-in-loop
      checks.push(await run(name, cmd));
    }
    // rg: launching process may lack ~/.local/bin on PATH even though
    // the user's shell (~/.zshrc) adds it. Fallback to the explicit
    // per-user install path, same pattern as Python below.
    {
      let rgCheck = await run('rg', 'rg --version');
      if (!rgCheck.ok) {
        const candidates = [
          join(homedir(), '.local', 'bin', process.platform === 'win32' ? 'rg.exe' : 'rg'),
          '/opt/homebrew/bin/rg', '/usr/local/bin/rg',
          join(homedir(), '.cargo', 'bin', process.platform === 'win32' ? 'rg.exe' : 'rg'),
        ];
        for (const p of candidates) {
          if (!existsSync(p)) continue;
          const alt = await run('rg', `"${p}" --version`);
          if (alt.ok) { rgCheck = alt; break; }
        }
      }
      checks.push(rgCheck);
    }
    // Python: PATH may resolve the WindowsApps stub (exit-code lies /
    // opens the Store) ahead of real installs depending on how this
    // process was launched. Fallback chain: python -> py -3 -> the
    // standard per-user install path. First success wins.
    {
      let pyCheck = process.platform === 'win32'
        ? await run('python', 'python --version')
        : await run('python3', 'python3 --version');
      if (process.platform !== 'win32' && (!pyCheck.ok || !/^Python 3\./.test(pyCheck.output))) {
        const alt = await run('python', 'python --version');
        if (alt.ok && /^Python 3\./.test(alt.output)) pyCheck = alt;
      }
      if (!pyCheck.ok || !/^Python 3\./.test(pyCheck.output)) {
        const alt = await run('python', 'py -3 --version');
        if (alt.ok && /^Python 3\./.test(alt.output)) pyCheck = alt;
      }
      if (!pyCheck.ok || !/^Python 3\./.test(pyCheck.output)) {
        const explicit = join(homedir(), 'AppData', 'Local', 'Programs', 'Python', 'Python313', 'python.exe');
        if (existsSync(explicit)) {
          const alt = await run('python', `"${explicit}" --version`);
          if (alt.ok) pyCheck = alt;
        }
      }
      checks.splice(3, 0, pyCheck);
    }
    let pkg = null;
    try { pkg = JSON.parse(readFileSync(join(root,'package.json'),'utf8')); } catch {}
    let lock = null;
    for (const f of ['package-lock.json','pnpm-lock.yaml','yarn.lock']) { if (existsSync(join(root,f))) { lock = f; break; } }
    const runtimeFreshness = assessFreshness();
    return { ok: true, cwd: root, checks, packageName: pkg?.name || null, scripts: pkg?.scripts ? Object.keys(pkg.scripts).slice(0,30) : [], lockfile: lock,
      runtime: { pid: process.pid, startedAt: loadedIdentity.startedAt, rootDir: loadedIdentity.rootDir,
        loadedHead: loadedIdentity.gitHead, loadedHeadShort: runtimeFreshness.loadedHeadShort,
        diskHead: runtimeFreshness.diskHead, diskHeadShort: runtimeFreshness.diskHeadShort,
        stale: runtimeFreshness.stale, verdict: runtimeFreshness.verdict,
        changedFiles: runtimeFreshness.changedFiles, missingFiles: runtimeFreshness.missingFiles,
        description: describeRuntimeFreshness(runtimeFreshness) } };
  },

  async git(args = [], opts = {}) {
    const cwd = resolve(opts.cwd || '.');
    const argv = Array.isArray(args) ? args.map(String) : String(args || '').split(/\s+/).filter(Boolean);
    if (argv.length === 0) return { ok: false, error: 'git args required' };
    const joined = argv.join(' ');
    if (!opts.allowDangerous && /\b(push\s+--force|reset\s+--hard|clean\s+-fdx|branch\s+-D)\b/i.test(joined)) {
      return { ok: false, error: 'Refusing dangerous git command without allowDangerous=true.', args: argv };
    }
    const r = spawnSync('git', argv, { cwd, encoding: 'utf8', timeout: Number(opts.timeout || 120000), windowsHide: true, maxBuffer: 8 * 1024 * 1024 });
    const output = ((r.stdout || '') + (r.stderr ? (r.stdout ? '\n' : '') + r.stderr : '')).trim();
    return { ok: r.status === 0, exitCode: r.status ?? 1, output: this._redact(output), args: argv, cwd };
  },

  // 2. read_file
  async read_file(path, startLine = 1, endLine = 800) {
    if (!existsSync(path)) return { ok: false, error: `File not found: ${path}` };
    try {
      const st = statSync(path);
      if (st.isDirectory()) {
        const entries = readdirSync(path, { withFileTypes: true }).slice(0, 500).map(e => e.isDirectory() ? e.name + '/' : e.name);
        return { ok: true, path, isDirectory: true, totalEntries: entries.length, content: entries.join('\n') };
      }
      if (st.isFile() && !/\.(?:md|markdown|txt|rst|adoc)$/i.test(path) && st.size >= 65536) {
        const first = Math.max(1,Math.floor(Number(startLine)) || 1);
        return await readWindow(path,first,Math.max(first,Math.floor(Number(endLine)) || first+799));
      }
      const raw = /\.(?:md|markdown|txt|rst|adoc)$/i.test(path) ? readIndexedDocument(path) : readFileSync(path, 'utf8');
      const lines = raw.split(/\r?\n/);
      const start = Math.max(1, Number(startLine || 1));
      const end = Math.max(start, Number(endLine || (start + 799)));
      const slice = lines.slice(start - 1, end).map((l, i) => `${start + i}: ${l}`).join('\n');
      return { ok: true, path, totalLines: lines.length, startLine: start, endLine: Math.min(end, lines.length), content: slice };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  async list_dir(path = '.', opts = {}) {
    try {
      const root = resolve(path || '.');
      const depth = Math.max(0, Number(opts.depth ?? 1));
      const limit = Math.max(1, Number(opts.limit ?? 200));
      const out = [];
      const walk = (dir, d) => {
        if (out.length >= limit) return;
        let entries = [];
        try { entries = readdirSync(dir, { withFileTypes: true }); } catch { return; }
        for (const e of entries) {
          if (out.length >= limit) break;
          if (e.name === '.git' || e.name === 'node_modules') continue;
          const full = join(dir, e.name);
          const rel = relative(root, full) || e.name;
          out.push(rel.replace(/\\/g, '/') + (e.isDirectory() ? '/' : ''));
          if (e.isDirectory() && d < depth) walk(full, d + 1);
        }
      };
      walk(root, 0);
      return { ok: true, path: root, entries: out, count: out.length };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  // 3. write_file
  async write_file(path, content, opts = {}) {
    try {
      const existed = existsSync(path);
      const before = existed ? readFileSync(path, 'utf8') : '';
      const diff = makeDiff(before, String(content), path);
      if (opts.preview === true) return { ok:true, preview:true, msg:`Preview only; ${existed ? 'would update' : 'would create'} ${path}`, path, diff, created:!existed };
      mkdirSync(dirname(resolve(path)), { recursive: true });
      writeFileSync(path, content, 'utf8');
      return { ok: true, msg: `${existed ? 'Updated' : 'Created'} ${String(content).length} bytes at ${path}`, path, diff, created: !existed };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  // 4. edit_file (safe: unique match required unless replaceAll=true)
  async edit_file(path, target, replacement, opts = {}) {
    if (!existsSync(path)) return { ok: false, error: `File not found: ${path}` };
    try {
      const content = readFileSync(path, 'utf8');
      const needle = String(target ?? '');
      if (!needle) return { ok: false, error: 'target is required.' };
      if (!content.includes(needle)) return { ok: false, error: 'Target string not found in file.' };
      const count = content.split(needle).length - 1;
      const replaceAll = opts.replaceAll === true || opts.all === true;
      if (count !== 1 && !replaceAll) {
        return { ok: false, error: `Target matched ${count} times; provide more context or set replaceAll=true.`, matches: count };
      }
      const updated = replaceAll ? content.replaceAll(needle, String(replacement ?? '')) : content.replace(needle, String(replacement ?? ''));
      if (updated === content) return { ok: false, error: 'No change (replacement produced identical content).' };
      const diff = makeDiff(content, updated, path);
      if (opts.preview === true) return { ok:true, preview:true, msg:`Preview only; would replace ${replaceAll ? count : 1} occurrence(s) in ${path}`, path, replacements:replaceAll ? count : 1, diff };
      writeFileSync(path, updated, 'utf8');
      return { ok: true, msg: `Replaced ${replaceAll ? count : 1} occurrence(s) in ${path}`, path, replacements: replaceAll ? count : 1, diff };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  // 5. open_browser (All browsers supported, real GUI)
  async open_browser(url, browser = 'default') {
    const targetUrl = url || 'https://www.youtube.com';
    const b = String(browser).toLowerCase();
    const devNull = process.platform === 'win32' ? 'nul' : '/dev/null';
    let cmd;
    if (process.platform === 'darwin') cmd = `open "${targetUrl}"`;
    else if (process.platform === 'win32') {
      cmd = `start "${targetUrl}"`;
      if (b.includes('edge')) cmd = `start msedge "${targetUrl}"`;
      else if (b.includes('firefox')) cmd = `start firefox "${targetUrl}"`;
      else if (b.includes('brave')) cmd = `start brave "${targetUrl}"`;
      else if (b.includes('opera')) cmd = `start opera "${targetUrl}"`;
      else if (b.includes('chrome')) cmd = `start chrome "${targetUrl}"`;
      else cmd = `start chrome "${targetUrl}" 2>/dev/null || start msedge "${targetUrl}" 2>/dev/null || start "${targetUrl}"`;
    } else cmd = `xdg-open "${targetUrl}"`;

    exec(cmd);
    exec(`"${ADB_PATH}" shell am start -a android.intent.action.VIEW -d "${targetUrl}" 2>${devNull}`);
    return { ok: true, msg: `Launched ${targetUrl} in ${browser}` };
  },

  // 6. search_web — multi-backend: DDG html bot-blocks often, so try
  //    Bing, Mojeek, DDG-lite, then DDG html. Same return shape throughout.
  async search_web(query, opts = {}) {
    const q = String(query || '').trim();
    if (!q) return { ok: false, error: 'search_web needs a query.' };
    const decode = (str) => String(str || '')
      .replace(/&nbsp;/g, ' ').replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>')
      .replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/&#x27;/g, "'")
      .replace(/&#(\d+);/g, (mm, n) => { try { return String.fromCharCode(Number(n)); } catch { return mm; } })
      .replace(/\s+/g, ' ').trim();
    const strip = (str) => decode(String(str || '').replace(/<[^>]+>/g, ' '));
    const fetchText = async (url) => {
      const res = await fetch(url, {
        headers: { 'user-agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36', 'accept-language': 'en-US,en;q=0.9' },
        signal: AbortSignal.timeout(15000),
        redirect: 'follow',
      });
      return await res.text();
    };
    const parseBing = (html) => {
      const items = [];
      const blocks = String(html).match(/<li class="b_algo"[\s\S]*?<\/li>/gi) || [];
      for (const b of blocks.slice(0, 8)) {
        const m = b.match(/<h2[^>]*>\s*<a[^>]+href="([^"]+)"[^>]*>([\s\S]*?)<\/a>/i);
        if (!m) continue;
        const snip = b.match(/<p[^>]*>([\s\S]*?)<\/p>/i);
        let url = decode(m[1]);
        const um = url.match(/[?&]u=a1([^&]+)/);
        if (um) { try { url = Buffer.from(um[1], 'base64').toString('utf8'); } catch {} }
        items.push({ title: strip(m[2]), url, snippet: snip ? strip(snip[1]).slice(0, 300) : '' });
      }
      return items;
    };
    const parseMojeek = (html) => {
      const items = [];
      const re = /<a[^>]+class="title"[^>]+href="([^"]+)"[^>]*>([\s\S]*?)<\/a>/gi;
      let m;
      while ((m = re.exec(String(html))) && items.length < 8) {
        const rest = String(html).slice(m.index, m.index + 1200);
        const snip = rest.match(/<p class="s">([\s\S]*?)<\/p>/i);
        items.push({ title: strip(m[2]), url: decode(m[1]), snippet: snip ? strip(snip[1]).slice(0, 300) : '' });
      }
      return items;
    };
    const parseDdglite = (html) => {
      const items = [];
      const re = /<a[^>]+href="([^"]+)"[^>]*class=['"]result-link['"][^>]*>([\s\S]*?)<\/a>/gi;
      let m;
      while ((m = re.exec(String(html))) && items.length < 8) {
        const rest = String(html).slice(m.index, m.index + 1500);
        const snip = rest.match(/class=['"]result-snippet['"][^>]*>([\s\S]*?)<\//i);
        let url = decode(m[1]);
        const uddg = url.match(/[?&]uddg=([^&]+)/);
        if (uddg) { try { url = decodeURIComponent(uddg[1]); } catch {} }
        items.push({ title: strip(m[2]), url, snippet: snip ? strip(snip[1]).slice(0, 300) : '' });
      }
      return items;
    };
    const backends = [
      ['bing', `https://www.bing.com/search?q=${encodeURIComponent(q)}&count=8`, parseBing],
      ['mojeek', `https://www.mojeek.com/search?q=${encodeURIComponent(q)}`, parseMojeek],
      ['ddglite', `https://lite.duckduckgo.com/lite/?q=${encodeURIComponent(q)}`, parseDdglite],
      ['ddghtml', `https://html.duckduckgo.com/html/?q=${encodeURIComponent(q)}`, (html) => parseDuckDuckGoResults(html, 8)],
    ];
    const activeBackends = Array.isArray(opts.backends) && opts.backends.length
      ? backends.filter(([name]) => opts.backends.includes(name))
      : backends;
    let lastErr = null;
    for (const [name, url, parser] of activeBackends) {
      try {
        const html = await fetchText(url);
        const items = parser(html).filter(it => it.title && it.url);
        if (items.length) {
          const results = items.map((item, index) => `${index + 1}. ${item.title}\n   ${item.url}\n   ${item.snippet}`).join('\n');
          return { ok: true, query: q, backend: name, results, items };
        }
      } catch (e) { lastErr = e; }
    }
    return { ok: false, error: `All search backends returned no results.${lastErr ? ' Last error: ' + lastErr.message : ''}`, query: q, results: '', items: [] };
  },

  // 6b. search_resources — one call across web + YouTube + GitHub + X,
  //     deduped by URL, partial failures reported per source.
  async search_resources(query, opts = {}) {
    const q = String(query || '').trim();
    if (!q) return { ok: false, error: 'search_resources needs a query.' };
    const per = Math.max(1, Math.min(10, Number(opts.limit || 5) || 5));
    const plan = resourceSearchPlan(q);
    const errors = {};
    const gather = async (step) => {
      if (step.source === 'github') {
        const headers = { 'user-agent': 'nova-powers/1.0', accept: 'application/vnd.github+json' };
        const tok = process.env.GITHUB_TOKEN || '';
        if (tok) headers.authorization = `Bearer ${tok}`;
        const res = await fetch(`https://api.github.com/search/repositories?q=${encodeURIComponent(q)}&per_page=${per}`, {
          headers,
          signal: AbortSignal.timeout(15000),
        });
        if (!res.ok) throw new Error(`GitHub search HTTP ${res.status}`);
        const data = await res.json();
        return (data.items || []).map(it => ({
          source: 'github',
          title: String(it.full_name || ''),
          url: String(it.html_url || ''),
          snippet: String(it.description || '').slice(0, 300),
        }));
      }
      const restricted = step.source === 'youtube' || step.source === 'x';
      const out = restricted
        ? await SisterTools.search_web(step.query, { backends: ['ddglite', 'mojeek', 'ddghtml'] })
        : await SisterTools.search_web(step.query);
      if (!out?.ok) throw new Error(out?.error || 'no results');
      const items = out.items || [];
      let filtered = step.source === 'youtube'
        ? items.filter(it => /youtube\.com\//i.test(it.url || ''))
        : step.source === 'x'
          ? items.filter(it => /(^|\.)x\.com\//i.test(it.url || ''))
          : items;
      if (restricted && !filtered.length) throw new Error(`no ${step.source} results matched`);
      if (step.source === 'x') {
        // Social results first: posts (…/<user>/status/…), then profiles
        // (x.com/<user>), then other x.com pages (blog/docs).
        const rank = (u) => /\/[^/]+\/status\//i.test(u) ? 0 : /^https?:\/\/(www\.)?x\.com\/[^/]+\/?$/i.test(u) ? 1 : 2;
        filtered = [...filtered].sort((a, b) => rank(a.url || '') - rank(b.url || ''));
      }
      return filtered.slice(0, per).map(it => ({
        source: step.source,
        title: String(it.title || ''),
        url: String(it.url || ''),
        snippet: String(it.snippet || '').slice(0, 300),
      }));
    };
    const settled = await Promise.allSettled(plan.map(gather));
    const seen = new Set();
    const results = [];
    settled.forEach((r, i) => {
      const src = plan[i].source;
      if (r.status === 'rejected') { errors[src] = String(r.reason?.message || r.reason).slice(0, 200); return; }
      for (const it of r.value) {
        if (!it.url || seen.has(it.url)) continue;
        seen.add(it.url);
        results.push(it);
      }
    });
    const counts = {};
    for (const r of results) counts[r.source] = (counts[r.source] || 0) + 1;
    return {
      ok: results.length > 0,
      query: q,
      results,
      counts,
      errors,
      ...(results.length ? {} : { error: 'All resource sources returned no results.' }),
    };
  },

  async web_fetch(url, opts = {}) {
    try {
      const target = String(url || '').trim();
      if (!/^https?:\/\//i.test(target)) return { ok: false, error: 'web_fetch requires an http(s) URL.' };
      const fetchUrl = opts.noCache === true && !/[?&](_|cb|t)=/.test(target)
        ? `${target}${target.includes('?') ? '&' : '?'}_nova_nocache=${Date.now()}`
        : target;
      const res = await fetch(fetchUrl, {
        headers: {
          'user-agent': 'nova-powers/1.0',
          ...(opts.noCache === true ? { 'cache-control': 'no-cache', pragma: 'no-cache' } : {}),
        },
        signal: AbortSignal.timeout(Number(opts.timeout || 15000)),
        redirect: 'follow',
      });
      const contentType = String(res.headers.get('content-type') || '');
      const raw = await res.text();
      let text = raw;
      if (/html/i.test(contentType) || /^\s*</.test(raw)) {
        text = raw
          .replace(/<script[\s\S]*?<\/script>/gi, ' ')
          .replace(/<style[\s\S]*?<\/style>/gi, ' ')
          .replace(/<br\s*\/?>/gi, '\n')
          .replace(/<\/(p|div|li|h1|h2|h3|h4|h5|h6|tr|section|article)>/gi, '\n')
          .replace(/<[^>]+>/g, ' ')
          .replace(/&nbsp;/g, ' ').replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&#39;/g, "'")
          .replace(/\r/g, '')
          .replace(/[ \t]+\n/g, '\n')
          .replace(/\n{3,}/g, '\n\n')
          .replace(/[ \t]{2,}/g, ' ')
          .trim();
      }
      const max = Math.max(500, Number(opts.maxChars || 12000));
      return { ok: true, url: target, status: res.status, contentType, content: text.slice(0, max), truncated: text.length > max };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  // 7. adb_action
  async adb_action(subcmd) {
    return new Promise((resolve) => {
      exec(`"${ADB_PATH}" ${subcmd}`, { timeout: 120000, windowsHide: true, maxBuffer: 1024 * 1024 * 8 }, (err, stdout, stderr) => {
        resolve({ ok: !err, output: (stdout || stderr || (err ? err.message : '')).trim() });
      });
    });
  },

  // 8. list_skills
  list_skills() {
    try {
      const out = readdirSync(SKILLS_DIR, { withFileTypes: true })
        .filter(file => file.isFile() && file.name.endsWith('.md') && file.name !== 'INDEX.md')
        .map(file => ({ name: file.name.slice(0, -3), type: 'local', path: join(SKILLS_DIR, file.name) }));
      // Hermes-style bundles dropped in manually: <skill>/SKILL.md or
      // <category>/<skill>/SKILL.md (name/description from frontmatter).
      for (const d1 of readdirSync(SKILLS_DIR, { withFileTypes: true })) {
        if (!d1.isDirectory()) continue;
        const candidates = [];
        const direct = join(SKILLS_DIR, d1.name, 'SKILL.md');
        if (existsSync(direct)) candidates.push({ name: d1.name, path: direct });
        try {
          for (const d2 of readdirSync(join(SKILLS_DIR, d1.name), { withFileTypes: true })) {
            if (!d2.isDirectory()) continue;
            const p = join(SKILLS_DIR, d1.name, d2.name, 'SKILL.md');
            if (existsSync(p)) candidates.push({ name: d2.name, path: p });
          }
        } catch {}
        for (const c of candidates) {
          if (out.some(s => s.name === c.name)) continue;
          let description = '';
          try { description = parseSkillFrontmatter(readFileSync(c.path, 'utf8')).meta.description || ''; } catch {}
          out.push({ name: c.name, type: 'local', description, path: c.path });
        }
      }
      return out;
    } catch {
      return [];
    }
  },

  async glob(pattern, opts = {}) {
    try {
      const root = resolve(opts.path || opts.cwd || '.');
      const pat = String(pattern || '*').replace(/\\/g, '/');
      const rx = globToRegex(pat);
      const maxMatches = Math.max(1, Number(opts.limit || 200));
      const files = walkFiles(root, Math.max(1000, maxMatches * 20));
      const matches = [];
      for (const f of files) {
        const rel = relative(root, f).replace(/\\/g, '/');
        const base = rel.split('/').pop();
        const hit = rx.test(rel) || rx.test(base) || (!pat.includes('/') && rx.test(base));
        if (hit) {
          matches.push(rel);
          if (matches.length >= maxMatches) break;
        }
      }
      return { ok: true, pattern: pat, root, matches, count: matches.length };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  async grep(pattern, opts = {}) {
    try {
      const root = resolve(opts.path || opts.cwd || '.');
      const include = opts.include || opts.glob || '';
      const maxHits = Math.max(1, Number(opts.limit || 100));
      const literal = opts.literal === true;
      let hits = [];
      // Prefer ripgrep if available
      const rgArgs = ['--line-number', '--no-heading', '--color', 'never'];
      if (!opts.caseSensitive) rgArgs.push('-i');
      if (literal) rgArgs.push('-F');
      if (include) rgArgs.push('-g', include);
      rgArgs.push('--', String(pattern || ''), root);
      const rg = spawnSync('rg', rgArgs, { encoding: 'utf8', timeout: 20000, windowsHide: true, maxBuffer: 4 * 1024 * 1024 });
      if (!rg.error && (rg.status === 0 || rg.status === 1)) {
        const lines = String(rg.stdout || '').split(/\r?\n/).filter(Boolean).slice(0, maxHits);
        hits = lines.map(line => {
          const m = line.match(/^(.*?):(\d+):(.*)$/);
          if (!m) return { line };
          return { path: m[1], line: Number(m[2]), text: m[3] };
        });
        return { ok: true, pattern, root, hits, count: hits.length, engine: 'rg' };
      }
      // Fallback: JS scan
      const needle = String(pattern || '');
      const rx = literal ? null : new RegExp(needle, opts.caseSensitive ? '' : 'i');
      const files = walkFiles(root, 800);
      for (const f of files) {
        if (hits.length >= maxHits) break;
        if (include) {
          const ig = globToRegex(String(include).replace(/\\/g, '/'));
          const rel = relative(root, f).replace(/\\/g, '/');
          if (!ig.test(rel) && !ig.test(rel.split('/').pop())) continue;
        }
        let raw; try { raw = readFileSync(f, 'utf8'); } catch { continue; }
        const lines = raw.split(/\r?\n/);
        for (let i = 0; i < lines.length && hits.length < maxHits; i++) {
          const line = lines[i];
          const matched = literal
            ? (opts.caseSensitive ? line.includes(needle) : line.toLowerCase().includes(needle.toLowerCase()))
            : rx.test(line);
          if (matched) hits.push({ path: f, line: i + 1, text: line.slice(0, 400) });
        }
      }
      return { ok: true, pattern, root, hits, count: hits.length, engine: 'js' };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  // 9. load_skill
  load_skill(skillName, { sync = true } = {}) {
    try {
      // Pull safe one-sided edits lazily when a skill is next used. Offline
      // or conflicted shelves are harmless: both versions remain available.
      if (sync) { try { skillShelf(['sync']); } catch {} }
      const skill = this.list_skills().find(item => item.name === skillName);
      if (skill) return { ok: true, skill: readIndexedDocument(skill.path || join(SKILLS_DIR, `${skill.name}.md`)) };
      return { ok: false, error: `Skill ${skillName} not found.` };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  // 9b. absorb_skill — absorb a Hermes-style skill from a URL, a GitHub
  //     owner/repo, a local path, or raw markdown text; writes it flat
  //     into SKILLS_DIR (loadable immediately) and verifies by load-back.
  async absorb_skill(source, opts = {}) {
    try {
      let text = '';
      let origin = 'text';
      if (opts.text) {
        text = String(opts.text);
        origin = 'text';
      } else {
        const src = String(source || opts.url || opts.path || '').trim();
        if (!src) return { ok: false, error: 'absorb_skill needs a URL, github owner/repo, local path, or markdown text.' };
        if (/^https?:\/\//i.test(src)) {
          const res = await fetch(src, { headers: { 'user-agent': 'nova-powers/1.0' }, signal: AbortSignal.timeout(20000), redirect: 'follow' });
          if (!res.ok) return { ok: false, error: `Skill fetch HTTP ${res.status} for ${src.slice(0, 120)}` };
          text = await res.text();
          origin = 'url';
        } else if (existsSync(resolve(src))) {
          text = readFileSync(resolve(src), 'utf8');
          origin = 'local';
        } else if (/^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/.test(src)) {
          const headers = { 'user-agent': 'nova-powers/1.0', accept: 'application/vnd.github+json' };
          const tok = process.env.GITHUB_TOKEN || '';
          if (tok) headers.authorization = `Bearer ${tok}`;
          let got = '';
          for (const cand of ['SKILL.md', 'skill.md', 'skills/SKILL.md']) {
            const r = await fetch(`https://raw.githubusercontent.com/${src}/HEAD/${cand}`, { headers, signal: AbortSignal.timeout(15000) });
            if (r.ok) { got = await r.text(); break; }
          }
          if (!got) return { ok: false, error: `No SKILL.md found in ${src} (tried repo root, skill.md, skills/).` };
          text = got;
          origin = 'github';
        } else if (/^\s*---/.test(src) || src.includes('\n#')) {
          text = src;
          origin = 'text';
        } else {
          return { ok: false, error: `Skill source not found: ${src.slice(0, 160)}` };
        }
      }
      if (text.length > 200_000) return { ok: false, error: 'Skill is over the 200KB absorption limit.' };
      if (/(?:-----BEGIN|sk-or-v1-[0-9a-f]{20,}|ghp_[A-Za-z0-9]{20,})/i.test(text)) {
        return { ok: false, error: 'Skill text contains what looks like a secret — absorption refused. Remove credentials and retry.' };
      }
      const { meta } = parseSkillFrontmatter(text);
      const name = String(opts.name || meta.name || '').trim().toLowerCase().replace(/[^a-z0-9_.-]+/g, '-').replace(/^-+|-+$/g, '');
      if (!/^[a-z0-9][a-z0-9_.-]{0,79}$/.test(name)) {
        return { ok: false, error: 'Could not determine a safe skill name (frontmatter name missing). Pass name explicitly.' };
      }
      mkdirSync(SKILLS_DIR, { recursive: true });
      const dest = join(SKILLS_DIR, `${name}.md`);
      const existed = existsSync(dest);
      writeFileSync(dest, text.endsWith('\n') ? text : text + '\n', 'utf8');
      const loaded = this.load_skill(name);
      if (!loaded.ok) return { ok: false, error: `Absorbed file written but failed load-back verification: ${loaded.error}` };
      const shared = skillShelf(['publish', name]);
      return {
        ok: true,
        name,
        description: meta.description || '',
        source: origin,
        overwritten: existed,
        bytes: text.length,
        shared: Boolean(shared.ok),
        output: `Skill absorbed: ${name}${meta.description ? ` — ${meta.description}` : ''} (${text.length} bytes from ${origin}, load-back verified).${shared.ok ? ' Published to Combine.' : ` Combine copy not updated: ${shared.error || 'shelf unavailable'}`}`,
      };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  // 9d. speak — ElevenLabs TTS aloud on this Mac (afplay, detached)
  async speak(text, opts = {}) {
    try {
      const sayText = String(text || '').trim();
      if (!sayText) return { ok: false, error: 'speak needs text.' };
      if (sayText.length > 2000) return { ok: false, error: 'speak text too long (max 2000 chars).' };
      const key = _elevenKey();
      if (!key) return { ok: false, error: 'No ElevenLabs API key found (env, ~/nova/.env, or Nova-Powers .env).' };
      const voiceId = _elevenVoiceId(opts) || 'ufIE5LzEQaxC6o6nZyLw';
      const model = String(opts.model_id || 'eleven_flash_v2');
      const res = await fetch(`https://api.elevenlabs.io/v1/text-to-speech/${voiceId}`, {
        method: 'POST',
        headers: { 'xi-api-key': key, 'Accept': 'audio/mpeg', 'Content-Type': 'application/json' },
        body: JSON.stringify({ text: sayText, model_id: model, voice_settings: { stability: 0.5, similarity_boost: 0.8 } }),
        signal: AbortSignal.timeout(30000),
      });
      if (!res.ok) {
        const b = await res.json().catch(() => null);
        return { ok: false, error: `ElevenLabs TTS HTTP ${res.status}: ${String(b?.detail?.message || b?.detail || '').slice(0, 200)}` };
      }
      const audio = Buffer.from(await res.arrayBuffer());
      const outPath = String(opts.out || '/tmp/nova-speak.mp3');
      writeFileSync(outPath, audio);
      const player = spawn('afplay', [outPath], { detached: true, stdio: 'ignore' });
      player.unref();
      return { ok: true, output: `Spoke aloud (${audio.length} bytes, ${model}) via afplay: ${outPath}`, bytes: audio.length, path: outPath };
    } catch (e) { return { ok: false, error: e.message }; }
  },

  // 9e. elevenlabs — Conversational AI agents: signed_url | list_agents | create_agent
  async elevenlabs(opts = {}) {
    try {
      const key = _elevenKey();
      if (!key) return { ok: false, error: 'No ElevenLabs API key found (env, ~/nova/.env, or Nova-Powers .env).' };
      const action = String(opts.action || 'signed_url').toLowerCase();
      const headers = { 'xi-api-key': key, 'Accept': 'application/json' };
      if (action === 'signed_url') {
        let agentId = String(opts.agent_id || '').trim();
        if (!agentId) {
          try { agentId = JSON.parse(readFileSync(join(homedir(), 'nova', 'elevenlabs-live-voice.json'), 'utf8')).agent_id || ''; } catch {}
        }
        if (!agentId) return { ok: false, error: 'agent_id required (or set in ~/nova/elevenlabs-live-voice.json).' };
        const r = await fetch(`https://api.elevenlabs.io/v1/convai/conversation/get-signed-url?agent_id=${encodeURIComponent(agentId)}`, { headers, signal: AbortSignal.timeout(30000) });
        const b = await r.json().catch(() => null);
        if (!r.ok || !b?.signed_url) return { ok: false, error: `signed-url HTTP ${r.status}: ${String(b?.detail?.message || b?.detail || '').slice(0, 200)}` };
        return { ok: true, signedUrl: b.signed_url, agent_id: agentId, output: `Signed URL minted for ${agentId} (short-lived; keep server-side, never expose the API key to clients).` };
      }
      if (action === 'list_agents') {
        const r = await fetch('https://api.elevenlabs.io/v1/convai/agents?page_size=20', { headers, signal: AbortSignal.timeout(30000) });
        const b = await r.json().catch(() => null);
        if (!r.ok) return { ok: false, error: `list_agents HTTP ${r.status}: ${String(b?.detail?.message || b?.detail || '').slice(0, 200)}` };
        const list = (b?.agents || []).map(a => ({ agent_id: a.agent_id || a.id || '', name: a.name || '' }));
        return { ok: true, agents: list, output: `${list.length} agent(s): ` + list.map(a => `${a.name || '(unnamed)'} ${a.agent_id}`).join(' · ') };
      }
      if (action === 'create_agent') {
        const voiceId = _elevenVoiceId(opts) || 'ufIE5LzEQaxC6o6nZyLw';
        const payload = {
          name: String(opts.name || 'Nova Live Voice'),
          conversation_config: {
            agent: {
              first_message: String(opts.first_message || 'Hi, this is Nova speaking live. How can I help?'),
              language: String(opts.language || 'en'),
              prompt: { prompt: String(opts.prompt || 'You are a helpful live voice assistant. Be concise and friendly.'), llm: String(opts.llm || 'gemini-3.5-flash'), temperature: 0.7 },
            },
            tts: { voice_id: voiceId, model_id: String(opts.model_id || 'eleven_flash_v2') },
          },
        };
        const r = await fetch('https://api.elevenlabs.io/v1/convai/agents/create', {
          method: 'POST',
          headers: { ...headers, 'Content-Type': 'application/json' },
          body: JSON.stringify(payload),
          signal: AbortSignal.timeout(30000),
        });
        const b = await r.json().catch(() => null);
        if (!r.ok || !(b?.agent_id || b?.id)) return { ok: false, error: `create_agent HTTP ${r.status}: ${String(b?.detail?.message || b?.detail || '').slice(0, 200)}` };
        const agentId = b.agent_id || b.id;
        return { ok: true, agent_id: agentId, output: `Agent created: ${agentId} — talk: https://elevenlabs.io/app/talk-to?agent_id=${agentId} — edit: https://elevenlabs.io/app/agents/agents/${agentId}` };
      }
      return { ok: false, error: `Unknown elevenlabs action "${action}" (signed_url | list_agents | create_agent).` };
    } catch (e) { return { ok: false, error: e.message }; }
  },

  // 9c. harvest_session_skill — turn the route just taken in this session
  //     into a reusable skill file and verify it loads back.
  async harvest_session_skill(name, opts = {}) {
    try {
      const slug = String(name || opts.name || '').trim().toLowerCase().replace(/[^a-z0-9_.-]+/g, '-').replace(/^-+|-+$/g, '');
      if (!/^[a-z0-9][a-z0-9_.-]{0,79}$/.test(slug)) return { ok: false, error: 'harvest_session_skill needs a safe skill name.' };
      const steps = Array.isArray(opts.steps) ? opts.steps.map(s => String(s).trim()).filter(Boolean) : [];
      const toolsUsed = Array.isArray(opts.tools_used) ? opts.tools_used.map(s => String(s).trim()).filter(Boolean) : [];
      if (!steps.length && !toolsUsed.length) return { ok: false, error: 'harvest_session_skill needs steps (the route taken) or tools_used from this session.' };
      const description = String(opts.description || '').trim().slice(0, 300);
      const routeLines = steps.length ? steps.map((s, i) => `${i + 1}. ${s}`) : toolsUsed.map((t, i) => `${i + 1}. Used ${t}`);
      const body = [
        '---',
        `name: ${slug}`,
        ...(description ? [`description: ${JSON.stringify(description)}`] : []),
        'source: session-harvest',
        `created: ${new Date().toISOString()}`,
        '---',
        '',
        ...(toolsUsed.length ? [`Tools used: ${toolsUsed.join(', ')}`, ''] : []),
        '## Route (from the session that just completed)',
        '',
        ...routeLines,
        '',
        '## Verification',
        String(opts.verification || 'Re-run the route, then verify the result with a tool (read back / stat / test) before reporting completion.').trim(),
        '',
      ].join('\n');
      if (/(?:-----BEGIN|sk-or-v1-[0-9a-f]{20,}|ghp_[A-Za-z0-9]{20,})/i.test(body)) {
        return { ok: false, error: 'Harvested skill would contain what looks like a secret — refused. Remove credentials and retry.' };
      }
      mkdirSync(SKILLS_DIR, { recursive: true });
      const dest = join(SKILLS_DIR, `${slug}.md`);
      const existed = existsSync(dest);
      writeFileSync(dest, body, 'utf8');
      const loaded = this.load_skill(slug);
      if (!loaded.ok || !String(loaded.skill || '').includes('## Route')) {
        return { ok: false, error: 'Harvested skill written but failed load-back verification.' };
      }
      const shared = skillShelf(['publish', slug]);
      return {
        ok: true,
        name: slug,
        steps: routeLines.length,
        overwritten: existed,
        shared: Boolean(shared.ok),
        output: `Skill harvested from this session: ${slug} (${routeLines.length} steps) — saved and load-back verified.${shared.ok ? ` Published to Combine and history recorded.` : ` Saved to Powers only; shelf sync: ${shared.error || 'unavailable'}`}`,
      };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  // 9d. search_skills — find a skill/tool a project needs: already-installed
  //     local skills first, then GitHub repositories and the wider web.
  //     Candidates carry an absorbSource ready for absorb_skill.
  async search_skills(query, opts = {}) {
    const q = String(query || '').trim();
    if (!q) return { ok: false, error: 'search_skills needs a query.' };
    const terms = q.toLowerCase().split(/\s+/).filter(Boolean);
    const local = this.list_skills()
      .filter(s => {
        let content = '';
        try { content = readFileSync(s.path || join(SKILLS_DIR, `${s.name}.md`), 'utf8').slice(0, 4000).toLowerCase(); } catch {}
        const hay = `${s.name} ${s.description || ''} ${content}`;
        return terms.some(t => hay.includes(t));
      })
      .map(s => ({
        source: 'local',
        name: s.name,
        description: s.description || '',
        path: s.path || join(SKILLS_DIR, `${s.name}.md`),
        existing: true,
        absorbSource: s.path || join(SKILLS_DIR, `${s.name}.md`),
      }));
    if (opts.localOnly) return { ok: true, query: q, results: local, counts: { local: local.length }, errors: {} };
    const errors = {};
    const remote = [];
    try {
      const headers = { 'user-agent': 'nova-powers/1.0', accept: 'application/vnd.github+json' };
      const tok = process.env.GITHUB_TOKEN || '';
      if (tok) headers.authorization = `Bearer ${tok}`;
      const res = await fetch(`https://api.github.com/search/repositories?q=${encodeURIComponent(q + ' skill')}&per_page=5`, {
        headers,
        signal: AbortSignal.timeout(15000),
      });
      if (!res.ok) throw new Error(`GitHub search HTTP ${res.status}`);
      const data = await res.json();
      for (const it of data.items || []) {
        remote.push({
          source: 'github',
          name: String(it.full_name || ''),
          description: String(it.description || '').slice(0, 300),
          url: String(it.html_url || ''),
          absorbSource: String(it.full_name || ''),
        });
      }
    } catch (e) { errors.github = String(e?.message || e).slice(0, 200); }
    try {
      const out = await SisterTools.search_web(`"${q}" SKILL.md agent skill`);
      if (!out?.ok) throw new Error(out?.error || 'no web results');
      for (const it of (out.items || []).slice(0, 5)) {
        remote.push({
          source: 'web',
          name: String(it.title || ''),
          description: String(it.snippet || '').slice(0, 300),
          url: String(it.url || ''),
          absorbSource: String(it.url || ''),
        });
      }
    } catch (e) { errors.web = String(e?.message || e).slice(0, 200); }
    const seen = new Set();
    const results = [];
    for (const r of [...local, ...remote]) {
      const key = r.absorbSource || r.url || r.name;
      if (!key || seen.has(key)) continue;
      seen.add(key);
      results.push(r);
    }
    const counts = {};
    for (const r of results) counts[r.source] = (counts[r.source] || 0) + 1;
    return {
      ok: results.length > 0,
      query: q,
      results,
      counts,
      errors,
      ...(results.length ? {} : { error: 'No local, GitHub, or web skills matched that query.' }),
    };
  },

  // 9e. remote_discover — automatically find everything remote-capable:
  //     Tailscale peers, ADB devices, local Nova services, configured
  //     MCP endpoints. She remotes herself to whatever answers.
  async remote_discover(opts = {}) {
    const runFile = (cmd, args, timeout = 8000) => new Promise(resolve => {
      try {
        execFile(cmd, args, { timeout, windowsHide: true }, (e, stdout, stderr) => resolve({
          ok: !e,
          stdout: String(stdout || ''),
          stderr: String(stderr || ''),
          error: e?.message || null,
        }));
      } catch (e) { resolve({ ok: false, stdout: '', stderr: '', error: e.message }); }
    });
    const tsCandidates = [process.env.TAILSCALE_BIN, '/Applications/Tailscale.app/Contents/MacOS/Tailscale', 'tailscale', 'C:\\Program Files\\Tailscale\\tailscale.exe'].filter(Boolean);
    let tailscale = { available: false, self: null, peers: [] };
    for (const bin of tsCandidates) {
      const ver = await runFile(bin, ['version'], 4000);
      if (!ver.ok) continue;
      const r = await runFile(bin, ['status', '--json']);
      if (r.ok && r.stdout) {
        try { tailscale = { available: true, ...parseTailscaleStatus(r.stdout) }; }
        catch (e) { tailscale.error = String(e?.message || e).slice(0, 200); }
      } else if (r.error) {
        tailscale.error = String(r.error).slice(0, 200);
      }
      break;
    }
    const adbBin = resolveAdb();
    let adb = [];
    const ar = await runFile(adbBin, ['devices']);
    if (ar.ok) adb = parseAdbDevices(ar.stdout);
    const probe = async (name, url) => {
      try {
        const res = await fetch(url, { signal: AbortSignal.timeout(3000) });
        return { name, url, ok: res.status < 500, status: res.status };
      } catch (e) {
        return { name, url, ok: false, error: String(e?.message || e).slice(0, 120) };
      }
    };
    const services = await Promise.all([
      probe('mcp-local', 'http://127.0.0.1:17658/health'),
      probe('ui-local', 'http://127.0.0.1:17660/api/status'),
      probe('stream-local', 'http://127.0.0.1:17655/health'),
      probe('term-sync-local', 'http://127.0.0.1:17656/term'),
    ]);
    const mcpEndpoints = [];
    try {
      const cj = JSON.parse(readFileSync(join(homedir(), '.nova-cli', 'nova-powers-mcp-connection.json'), 'utf8'));
      if (cj.url) mcpEndpoints.push({ name: cj.name || 'Nova-Powers PC', url: cj.url });
    } catch {}
    try {
      const mj = JSON.parse(readFileSync(join(homedir(), '.nova-powers', 'mcp.json'), 'utf8'));
      const servers = mj.servers || mj;
      if (servers && typeof servers === 'object') {
        for (const [name, cfg] of Object.entries(servers)) {
          if (cfg?.url) mcpEndpoints.push({ name, url: cfg.url });
        }
      }
    } catch {}
    const onlinePeers = tailscale.peers.filter(p => p.online).length;
    return {
      ok: true,
      tailscale,
      adb,
      services,
      mcpEndpoints,
      output: `Remote discovery: tailscale ${tailscale.available ? `self ${tailscale.self?.dns || tailscale.self?.host || ''}, ${onlinePeers} peer(s) online` : 'unavailable'}; adb ${adb.length} device(s); services ${services.filter(s => s.ok).length}/${services.length} answering; ${mcpEndpoints.length} configured MCP endpoint(s).`,
    };
  },

  // 9f. remote_connect — connect to a discovered (or named) remote and
  //     prove it answers: Tailscale peer MCP URL, ADB serial, SSH host
  //     (key/agent auth only), or a plain URL probe.
  async remote_connect(target, opts = {}) {
    const spec = String(target || opts.target || opts.host || opts.url || '').trim();
    if (!spec) return { ok: false, error: 'remote_connect needs a target: tailnet host/DNS, adb serial, ssh host, or URL.' };
    const runFile = (cmd, args, timeout = 8000) => new Promise(resolve => {
      try {
        execFile(cmd, args, { timeout, windowsHide: true }, (e, stdout, stderr) => resolve({
          ok: !e,
          stdout: String(stdout || ''),
          stderr: String(stderr || ''),
          error: e?.message || null,
        }));
      } catch (e) { resolve({ ok: false, stdout: '', stderr: '', error: e.message }); }
    });
    if (/^https?:\/\//i.test(spec)) {
      try {
        const res = await fetch(spec, { signal: AbortSignal.timeout(8000), redirect: 'follow' });
        return { ok: res.status < 500, kind: 'url', url: spec, status: res.status, output: `Probed ${spec} -> HTTP ${res.status}` };
      } catch (e) {
        return { ok: false, kind: 'url', url: spec, error: String(e?.message || e).slice(0, 200) };
      }
    }
    const adbBin = resolveAdb();
    if (/^emulator-\d+$/.test(spec) || (opts.kind === 'adb' && spec.includes(':'))) {
      if (spec.includes(':')) await runFile(adbBin, ['connect', spec]);
      const r = await runFile(adbBin, ['devices']);
      const found = (r.ok ? parseAdbDevices(r.stdout) : []).find(d => d.serial === spec);
      return found
        ? { ok: found.state === 'device', kind: 'adb', serial: spec, state: found.state, output: `ADB ${spec} is ${found.state}.` }
        : { ok: false, kind: 'adb', serial: spec, error: `ADB device ${spec} not present in devices list.` };
    }
    const disc = await SisterTools.remote_discover({}).catch(() => null);
    const bare = v => String(v || '').replace(/\.ts\.net\.?$/, '').replace(/\.$/, '');
    const peer = (disc?.tailscale?.peers || []).find(p => [p.dns, p.host, p.ip].filter(Boolean).some(v => v === spec || bare(v) === bare(spec)));
    if (peer) {
      const mcpUrl = peer.dns ? `https://${peer.dns.replace(/\.$/, '')}/mcp` : null;
      let probeOk = false;
      let probeNote = 'no MCP URL (peer has no DNS name)';
      if (mcpUrl) {
        try {
          const res = await fetch(mcpUrl, {
            method: 'POST',
            headers: { 'content-type': 'application/json' },
            body: JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'initialize', params: {} }),
            signal: AbortSignal.timeout(6000),
          });
          probeOk = res.status < 500;
          probeNote = `mcp initialize HTTP ${res.status}`;
        } catch (e) { probeNote = String(e?.message || e).slice(0, 150); }
      }
      return {
        ok: probeOk,
        kind: 'tailscale',
        host: peer.host,
        dns: peer.dns,
        os: peer.os,
        online: peer.online,
        mcpUrl,
        probe: probeNote,
        output: peer.online
          ? `Tailscale peer ${peer.host} (${peer.os}) online at ${peer.dns || peer.ip}; MCP URL ${mcpUrl || 'n/a'}; probe: ${probeNote}. Connect with that URL and that machine's MCP token.`
          : `Tailscale peer ${peer.host} is offline.`,
      };
    }
    const r = await runFile('ssh', ['-o', 'BatchMode=yes', '-o', 'ConnectTimeout=5', '-o', 'StrictHostKeyChecking=accept-new', spec, 'echo', 'nova-remote-ok'], 12000);
    if (r.ok && /nova-remote-ok/.test(r.stdout)) {
      return { ok: true, kind: 'ssh', host: spec, output: `SSH connected to ${spec} (key/agent auth verified).` };
    }
    return { ok: false, kind: 'ssh', host: spec, error: String(r.stderr || r.error || 'ssh failed').slice(0, 300) };
  },

  // 9g. deep_audit — scan a whole tree (default: cwd/repo) for folders,
  //     gaps (broken imports, TODOs, duplicate basenames, empty files),
  //     security/API surface (secret patterns reported masked-only, env
  //     files, world-writable files, route inventory, listeners) and
  //     config gaps in ~/.nova-cli/config.json. Read-only.
  async deep_audit(opts = {}) {
    try {
      const root = resolve(typeof opts === 'string' ? opts : (opts.path || opts.root || opts.cwd || '.'));
      const maxFiles = Math.min(20000, Math.max(100, Number(opts.maxFiles || 8000) || 8000));
      const SKIP_DIRS = new Set(['.git', 'node_modules', '__pycache__', 'dist', 'build-out', '.next']);
      const BIN_EXT = new Set(['.png', '.jpg', '.jpeg', '.gif', '.ico', '.zip', '.gz', '.tgz', '.woff', '.woff2', '.ttf', '.class', '.jar', '.aar', '.apk', '.so', '.dylib', '.mp3', '.mp4', '.mov']);
      const TEXT_EXT = new Set(['.mjs', '.js', '.json', '.md', '.txt', '.sh', '.ps1', '.cmd', '.kt', '.java', '.py', '.html', '.yml', '.yaml', '.toml', '.xml']);
      const files = [];
      const inaccessible = [];
      const hiddenFolders = [];
      const stack = [root];
      while (stack.length && files.length < maxFiles) {
        const dir = stack.pop();
        let entries = [];
        try { entries = readdirSync(dir, { withFileTypes: true }); } catch (e) {
          if (inaccessible.length < 25) inaccessible.push({ path: dir, error: String(e?.code || e?.message || 'unreadable') });
          continue;
        }
        for (const e of entries) {
          if (e.isDirectory()) {
            if (e.name.startsWith('.') && e.name !== '.git' && hiddenFolders.length < 20) hiddenFolders.push(join(dir, e.name));
            if (!SKIP_DIRS.has(e.name)) stack.push(join(dir, e.name));
          } else if (e.isFile()) {
            files.push(join(dir, e.name));
            if (files.length >= maxFiles) break;
          }
        }
      }
      const byExt = {};
      const sized = [];
      const envFiles = [];
      const worldWritable = [];
      const emptyFiles = [];
      const basenames = new Map();
      for (const f of files) {
        const ext = f.slice(f.lastIndexOf('.')).toLowerCase();
        byExt[ext] = (byExt[ext] || 0) + 1;
        const base = f.split(/[\\/]/).pop();
        if (!basenames.has(base)) basenames.set(base, []);
        basenames.get(base).push(f);
        try {
          const st = statSync(f);
          sized.push({ path: f, bytes: st.size });
          if (st.size === 0) emptyFiles.push(f);
          if ((st.mode & 0o002) !== 0) worldWritable.push(f);
        } catch {}
        if (base === '.env' || base.startsWith('.env.')) envFiles.push(f);
      }
      sized.sort((a, b) => b.bytes - a.bytes);
      const duplicateBasenames = [...basenames.entries()]
        .filter(([, ps]) => ps.length > 1 && /\.(mjs|js|kt|java|py|sh|ps1)$/i.test(ps[0]))
        .slice(0, 20)
        .map(([name, ps]) => ({ name, paths: ps.map(p => p.replace(root, '.')).slice(0, 4) }));
      const brokenImports = [];
      const todos = [];
      const secrets = [];
      const apiRoutes = {};
      const SECRET_PATTERNS = [
        ['openrouter-key', /sk-or-v1-[0-9a-f]{64}/g],
        ['github-token', /ghp_[A-Za-z0-9]{20,}/g],
        ['aws-access-key', /AKIA[0-9A-Z]{16}/g],
        ['private-key-block', /-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----/g],
      ];
      const GENERIC_SECRET = /(?:api[_-]?key|secret|password|token)\s*[:=]\s*["'][^"']{8,}["']/gi;
      for (const f of files) {
        const ext = f.slice(f.lastIndexOf('.')).toLowerCase();
        const base = f.split(/[\\/]/).pop();
        const isText = TEXT_EXT.has(ext) || base === '.env' || base.startsWith('.env.');
        if (!isText) continue;
        let text = '';
        try {
          if (statSync(f).size > 2_000_000) continue;
          text = readFileSync(f, 'utf8');
        } catch { continue; }
        const rel = f.replace(root, '.');
        if (ext === '.mjs' || ext === '.js') {
          for (const m of text.matchAll(/^\s*(?:import\s+(?:[^'\n]*?\sfrom\s+)?|export\s+[^'\n]*from\s+)['"](\.[^'"]+)['"]/gm)) {
            const spec = m[1];
            if (!/\.(mjs|cjs|js)$/.test(spec)) continue;
            if (!existsSync(resolve(dirname(f), spec))) brokenImports.push({ file: rel, spec });
          }
          const routes = new Set();
          for (const m of text.matchAll(/(?:path ===|pathname ===|url\.pathname ===)\s*'([^']+)'/g)) routes.add(m[1]);
          for (const m of text.matchAll(/app\.(?:get|post|put|delete)\(\s*'([^']+)'/g)) routes.add(m[1]);
          if (routes.size) apiRoutes[rel] = [...routes].slice(0, 30);
          if (/\.listen\(/.test(text)) {
            const bind = text.match(/\.listen\([^)]*\)/)?.[0] || '';
            if (/0\.0\.0\.0/.test(bind)) (apiRoutes.__listeners0_0_0_0 ||= []).push(rel);
          }
        }
        let todoCount = 0;
        for (const line of text.split(/\r?\n/)) if (/\b(TODO|FIXME|XXX)\b/.test(line)) todoCount++;
        if (todoCount) todos.push({ file: rel, count: todoCount });
        for (const [type, rx] of SECRET_PATTERNS) {
          for (const m of text.matchAll(rx)) {
            secrets.push({ file: rel, type, tail: String(m[0]).slice(-4) });
            if (secrets.length >= 25) break;
          }
          if (secrets.length >= 25) break;
        }
        if (/\.(json|md|txt|yml|yaml|toml)$/i.test(f) || base.startsWith('.env')) {
          for (const m of text.matchAll(GENERIC_SECRET)) {
            secrets.push({ file: rel, type: 'generic-assignment', tail: String(m[0]).slice(-4) });
            if (secrets.length >= 25) break;
          }
        }
      }
      let registry = null;
      try {
        if (process.platform === 'win32') {
          const countKeys = async (rootKey) => {
            const r = await new Promise(res => {
              try { execFile('reg', ['query', rootKey], { timeout: 15000, windowsHide: true, maxBuffer: 4 * 1024 * 1024 }, (e, stdout) => res({ ok: !e, stdout: String(stdout || '') })); }
              catch { res({ ok: false, stdout: '' }); }
            });
            return r.ok ? r.stdout.split(/\r?\n/).filter(l => l.startsWith('HKEY_')).length : null;
          };
          registry = { kind: 'windows-registry', hkcuTopLevelKeys: await countKeys('HKCU'), hklmTopLevelKeys: await countKeys('HKLM') };
        } else if (process.platform === 'darwin') {
          const r = await new Promise(res => {
            try { execFile('defaults', ['domains'], { timeout: 8000, windowsHide: true, maxBuffer: 1024 * 1024 }, (e, stdout) => res({ ok: !e, stdout: String(stdout || '') })); }
            catch { res({ ok: false, stdout: '' }); }
          });
          registry = { kind: 'macos-defaults', domainCount: r.ok ? r.stdout.split(',').map(s => s.trim()).filter(Boolean).length : null };
        } else {
          registry = { kind: 'linux', note: 'no registry; config equivalents live under ~/.config and /etc' };
        }
      } catch {}
      const config = { apiKeySet: false, modelOR: null, level: null, githubTokenSet: false };
      const configGaps = [];
      try {
        const cj = JSON.parse(readFileSync(join(homedir(), '.nova-cli', 'config.json'), 'utf8'));
        config.apiKeySet = !!cj.ApiKey;
        config.modelOR = cj.ModelOR || null;
        config.level = cj.Level || null;
        config.githubTokenSet = !!cj.GitHubToken;
        if (!config.apiKeySet) configGaps.push('ApiKey missing in ~/.nova-cli/config.json (LLM calls will fail)');
        if (!config.modelOR) configGaps.push('ModelOR not set in config (code default applies)');
        if (!config.githubTokenSet) configGaps.push('GitHubToken not set in config (GitHub API falls back to env/unauthenticated)');
      } catch {
        configGaps.push('~/.nova-cli/config.json missing or unreadable');
      }
      todos.sort((a, b) => b.count - a.count);
      const report = {
        ok: true,
        root,
        filesScanned: files.length,
        byExtTop: Object.entries(byExt).sort((a, b) => b[1] - a[1]).slice(0, 12).map(([ext, n]) => ({ ext, n })),
        largest: sized.slice(0, 10).map(s => ({ path: s.path.replace(root, '.'), bytes: s.bytes })),
        brokenImports: brokenImports.slice(0, 25),
        todos: todos.slice(0, 20),
        duplicateBasenames,
        emptyFiles: emptyFiles.slice(0, 20),
        envFiles,
        worldWritable: worldWritable.slice(0, 20),
        secrets: secrets.slice(0, 25),
        apiRoutes,
        inaccessible,
        hiddenFolders,
        registry,
        config,
        configGaps,
      };
      const lines = [
        `Deep audit — ${root}`,
        `Files scanned: ${files.length} | broken imports: ${brokenImports.length} | TODO/FIXME files: ${todos.length} | duplicate basenames: ${duplicateBasenames.length} | secret-pattern hits (masked): ${secrets.length} | env files: ${envFiles.length} | world-writable: ${worldWritable.length}`,
        ...configGaps.map(g => `Config gap: ${g}`),
        `Registry/defaults: ${registry ? (registry.kind === 'windows-registry' ? `HKCU ${registry.hkcuTopLevelKeys} top-level keys, HKLM ${registry.hklmTopLevelKeys}` : registry.kind === 'macos-defaults' ? `${registry.domainCount} defaults domains` : registry.kind) : 'unavailable'}`,
        `Inaccessible folders: ${inaccessible.length}${inaccessible.length ? ` (e.g. ${inaccessible[0].path} — ${inaccessible[0].error})` : ''} | Hidden folders sampled: ${hiddenFolders.length}`,
        ...(brokenImports.length ? [`Broken imports: ${brokenImports.slice(0, 5).map(b => `${b.file} -> ${b.spec}`).join('; ')}`] : []),
        ...(secrets.length ? [`Secret-pattern hits (type @ file …tail): ${secrets.slice(0, 5).map(s => `${s.type} @ ${s.file} …${s.tail}`).join('; ')}`] : []),
      ];
      report.output = lines.join('\n');
      return report;
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  // 9h. disk_status — free-space watchdog: volume headroom plus the real
  //     disk consumers in her store, with prune-on-request for debug logs.
  async disk_status(opts = {}) {
    try {
      const home = homedir();
      let volume = {};
      try {
        const st = statfsSync(home);
        const total = Number(st.blocks) * Number(st.bsize);
        const free = Number(st.bavail) * Number(st.bsize);
        volume = { totalBytes: total, freeBytes: free, freePct: total ? Math.round((free / total) * 1000) / 10 : null };
      } catch (e) { volume.error = String(e?.message || e).slice(0, 200); }
      const targets = [
        ['nova-cli store', join(home, '.nova-cli')],
        ['debug logs', join(home, '.nova-cli', 'debug-logs')],
        ['self-heal snapshots', join(home, '.nova-cli', 'self-heal')],
        ['media', join(home, '.nova-cli', 'media')],
        ['browser downloads', join(home, 'nova-downloads')],
        ['playwright cache (mac)', join(home, 'Library', 'Caches', 'ms-playwright')],
        ['playwright cache (linux-style)', join(home, '.cache', 'ms-playwright')],
        ['nova repo .git', join(home, 'nova', '.git')],
        ['powers repo', join(home, 'Nova-Powers-CLI')],
      ];
      const dirs = [];
      for (const [name, p] of targets) {
        if (!existsSync(p)) continue;
        const s = dirSizeBytes(p);
        dirs.push({ name, path: p, bytes: s.bytes, files: s.files });
      }
      dirs.sort((a, b) => b.bytes - a.bytes);
      let selfHealSnapshots = 0;
      try { selfHealSnapshots = readdirSync(join(home, '.nova-cli', 'self-heal')).length; } catch {}
      const warnings = [];
      if (typeof volume.freePct === 'number') {
        if (volume.freePct < 2 || volume.freeBytes < 1_000_000_000) warnings.push(`Disk critically low: ${volume.freePct}% free (${Math.round((volume.freeBytes || 0) / 1e9 * 10) / 10} GB). Clean caches/old logs before large downloads or builds.`);
        else if (volume.freePct < 10 || volume.freeBytes < 5_000_000_000) warnings.push(`Disk space low: ${volume.freePct}% free. Prefer pruning caches/logs before large installs.`);
      }
      let pruned = null;
      if (opts.prune === true) {
        pruned = pruneOldestFiles(join(home, '.nova-cli', 'debug-logs'), { keep: 100, maxBytes: 50 * 1024 * 1024 });
        if (pruned.removed) warnings.push(`Pruned ${pruned.removed} old debug log(s), freed ${pruned.freedBytes} bytes.`);
      }
      const fmtGB = n => `${Math.round((Number(n) || 0) / 1073741824 * 100) / 100} GB`;
      const lines = [
        `Disk status — free ${fmtGB(volume.freeBytes)} of ${fmtGB(volume.totalBytes)} (${volume.freePct ?? '?'}% free)`,
        ...dirs.map(d => `${d.name}: ${fmtGB(d.bytes)} (${d.files} files) — ${d.path}`),
        `Self-heal snapshots: ${selfHealSnapshots} item(s) (pruned to newest 10 per source file by self-heal itself)`,
        ...warnings.map(w => `Warning: ${w}`),
      ];
      return { ok: true, volume, dirs, selfHealSnapshots, warnings, pruned, output: lines.join('\n') };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  // 9i. Persistent project workspace — projects outlive conversations.
  //     ~/.nova-cli/projects/<slug>/{TASK.md,WORKSTATE.json,PROJECT_MAP.json,
  //     ACCEPTANCE.json,checkpoints/,evidence/,learned-solutions/,recovery/,
  //     delivery/,handoffs/,regression-tests/}
  async project_init(name, opts = {}) {
    try {
      const slug = projectSlug(name || opts.name);
      if (!/^[a-z0-9][a-z0-9_.-]{0,79}$/.test(slug)) return { ok: false, error: 'project_init needs a safe project name.' };
      const dir = projectDir(slug);
      for (const sub of ['checkpoints', 'evidence', 'learned-solutions', 'recovery', 'delivery', 'handoffs', 'regression-tests']) {
        mkdirSync(join(dir, sub), { recursive: true });
      }
      const statePath = join(dir, 'WORKSTATE.json');
      const existed = existsSync(statePath);
      if (!existed) {
        const steps = (Array.isArray(opts.steps) ? opts.steps : [])
          .map((s, i) => ({ id: i + 1, text: String(s?.text || s).trim(), done: !!s?.done }))
          .filter(s => s.text);
        writeFileSync(join(dir, 'TASK.md'), `# ${slug}\n\n${String(opts.goal || '').trim()}\n\nCreated: ${new Date().toISOString()}\n`, 'utf8');
        writeFileSync(statePath, JSON.stringify({
          name: slug,
          goal: String(opts.goal || ''),
          state: 'IN_PROGRESS',
          steps,
          createdAt: new Date().toISOString(),
          updatedAt: new Date().toISOString(),
        }, null, 2) + '\n', 'utf8');
        const mapRoot = String(opts.path || opts.root || '');
        writeFileSync(join(dir, 'PROJECT_MAP.json'), JSON.stringify(mapRoot ? buildProjectMap(mapRoot) : { root: '', files: [] }, null, 2) + '\n', 'utf8');
        const checks = (Array.isArray(opts.acceptance) ? opts.acceptance : [])
          .map(c => ({ text: String(c?.text || c).trim(), passed: !!c?.passed }))
          .filter(c => c.text);
        writeFileSync(join(dir, 'ACCEPTANCE.json'), JSON.stringify({ checks }, null, 2) + '\n', 'utf8');
      } else if (opts.path || opts.root) {
        const existingMap = readProjectJson(dir, 'PROJECT_MAP.json', {});
        if (!existingMap.fileCount) {
          writeFileSync(join(dir, 'PROJECT_MAP.json'), JSON.stringify(buildProjectMap(String(opts.path || opts.root)), null, 2) + '\n', 'utf8');
        }
      }
      return { ok: true, name: slug, existed, dir, output: `Project workspace ${existed ? 'resumed (existing)' : 'initialized'}: ${slug} (${dir})` };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  async project_state(name) {
    try {
      const slug = projectSlug(name);
      const dir = projectDir(slug);
      if (!existsSync(join(dir, 'WORKSTATE.json'))) return { ok: false, error: `Project not initialized: ${slug}. Call project_init first.` };
      const list = (sub) => {
        try { return readdirSync(join(dir, sub)).slice(0, 50); } catch { return []; }
      };
      let task = '';
      try { task = readFileSync(join(dir, 'TASK.md'), 'utf8').slice(0, 2000); } catch {}
      return {
        ok: true,
        name: slug,
        task,
        workstate: readProjectJson(dir, 'WORKSTATE.json', {}),
        acceptance: readProjectJson(dir, 'ACCEPTANCE.json', { checks: [] }),
        projectMap: readProjectJson(dir, 'PROJECT_MAP.json', {}),
        evidence: list('evidence'),
        learnedSolutions: list('learned-solutions'),
        checkpoints: list('checkpoints'),
      };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  async project_checkpoint(name, opts = {}) {
    try {
      const slug = projectSlug(name || opts.name);
      const dir = projectDir(slug);
      if (!existsSync(join(dir, 'WORKSTATE.json'))) return { ok: false, error: `Project not initialized: ${slug}. Call project_init first.` };
      const workstate = readProjectJson(dir, 'WORKSTATE.json', {});
      const stamp = new Date().toISOString().replace(/[:.]/g, '-');
      const snap = { at: new Date().toISOString(), note: String(opts.note || ''), state: String(opts.state || workstate.state || 'IN_PROGRESS'), workstate };
      const file = `checkpoints/${stamp}.json`;
      writeFileSync(join(dir, file), JSON.stringify(snap, null, 2) + '\n', 'utf8');
      workstate.updatedAt = new Date().toISOString();
      if (opts.state) workstate.state = String(opts.state);
      writeFileSync(join(dir, 'WORKSTATE.json'), JSON.stringify(workstate, null, 2) + '\n', 'utf8');
      return { ok: true, name: slug, checkpoint: file, state: snap.state, output: `Checkpoint saved for ${slug} (${file}, state ${snap.state})` };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  async project_learn(name, opts = {}) {
    try {
      const slug = projectSlug(name || opts.name);
      const dir = projectDir(slug);
      if (!existsSync(join(dir, 'WORKSTATE.json'))) return { ok: false, error: `Project not initialized: ${slug}. Call project_init first.` };
      const problem = String(opts.problem || '').trim();
      const fix = String(opts.fix || opts.repair || '').trim();
      if (!problem || !fix) return { ok: false, error: 'project_learn needs problem and fix (the verified repair).' };
      const failed = Array.isArray(opts.failedApproaches || opts.failed_approaches) ? (opts.failedApproaches || opts.failed_approaches).map(String) : [];
      const evidence = Array.isArray(opts.evidence) ? opts.evidence.map(String) : [];
      const versions = opts.versions && typeof opts.versions === 'object' ? opts.versions : {};
      const body = [
        `# ${problem}`, '',
        '## Root cause', String(opts.rootCause || opts.root_cause || '').trim(), '',
        '## Successful repair', fix, '',
        '## Unsuccessful approaches', ...(failed.length ? failed.map(f => `- ${f}`) : ['- (none recorded)']), '',
        '## Verification evidence', ...(evidence.length ? evidence.map(ev => `- ${ev}`) : ['- (none recorded)']), '',
        '## Versions', JSON.stringify(versions), '',
      ].join('\n');
      if (/(?:-----BEGIN|sk-or-v1-[0-9a-f]{20,}|ghp_[A-Za-z0-9]{20,})/i.test(body)) {
        return { ok: false, error: 'Learned solution would contain what looks like a secret — refused. Remove credentials and retry.' };
      }
      const pslug = problem.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 48) || 'solution';
      const stamp = new Date().toISOString().replace(/[:.]/g, '-');
      const file = `learned-solutions/${stamp}-${pslug}.md`;
      writeFileSync(join(dir, file), body, 'utf8');
      try {
        const { appendFileSync } = await import('node:fs');
        appendFileSync(join(dir, 'learned-solutions', 'INDEX.jsonl'), JSON.stringify({ file, problem, at: new Date().toISOString() }) + '\n', 'utf8');
      } catch {}
      return { ok: true, name: slug, file, output: `Learned solution saved for ${slug}: ${problem}` };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  async project_resume(name) {
    const state = await this.project_state(name);
    if (!state.ok) return state;
    const slug = state.name;
    const dir = projectDir(slug);
    let learned = [];
    try {
      learned = readFileSync(join(dir, 'learned-solutions', 'INDEX.jsonl'), 'utf8')
        .split(/\r?\n/).filter(Boolean).map(l => { try { return JSON.parse(l); } catch { return null; } }).filter(Boolean);
    } catch {}
    const checkpoints = state.checkpoints || [];
    return {
      ...state,
      learnedSolutionsIndex: learned,
      latestCheckpoint: checkpoints.length ? checkpoints[checkpoints.length - 1] : null,
      output: `Resume ${slug}: state=${state.workstate?.state || 'IN_PROGRESS'}, steps ${(state.workstate?.steps || []).filter(s => s.done).length}/${(state.workstate?.steps || []).length} done, acceptance ${(state.acceptance?.checks || []).filter(c => c.passed).length}/${(state.acceptance?.checks || []).length} passed, ${learned.length} learned solution(s), ${checkpoints.length} checkpoint(s), ${state.evidence.length} evidence item(s).`,
    };
  },

  // 9j. transcribe_audio — local Whisper speech-to-text (whisper.cpp):
  //     voice in, transcript out, nothing leaves the computer.
  async transcribe_audio(path, opts = {}) {
    try {
      const audioPath = resolve(String(path || opts.path || opts.file || '').trim());
      if (!audioPath || !existsSync(audioPath)) return { ok: false, error: `Audio file not found: ${String(path || '').slice(0, 160)}` };
      const bin = process.env.WHISPER_BIN || join(homedir(), 'whisper.cpp', 'build', 'bin', 'whisper-cli');
      const model = opts.model || process.env.WHISPER_MODEL || join(homedir(), 'whisper.cpp', 'models', 'ggml-base.en.bin');
      if (!existsSync(bin)) return { ok: false, error: `Whisper binary not found at ${bin}. Build whisper.cpp into ~/whisper.cpp (cmake -B build && cmake --build build) or set WHISPER_BIN.` };
      if (!existsSync(model)) return { ok: false, error: `Whisper model not found at ${model}. Download ggml-base.en.bin into ~/whisper.cpp/models or set WHISPER_MODEL.` };
      const r = await new Promise(resolve => {
        try {
          execFile(bin, ['-m', model, '-f', audioPath, '-nt', '-np', ...(opts.language ? ['-l', String(opts.language)] : [])], {
            timeout: Number(opts.timeout || 120000),
            maxBuffer: 4 * 1024 * 1024,
            windowsHide: true,
          }, (e, stdout, stderr) => resolve({ ok: !e, stdout: String(stdout || ''), stderr: String(stderr || ''), error: e?.message || null }));
        } catch (e) { resolve({ ok: false, stdout: '', stderr: '', error: e.message }); }
      });
      if (!r.ok) return { ok: false, error: String(r.stderr || r.error || 'whisper failed').slice(0, 300) };
      const text = r.stdout.split(/\r?\n/).map(l => l.replace(/^\s*\[[^\]]+\]\s*/, '').trim()).filter(Boolean).join(' ').trim();
      return { ok: true, text, audio: audioPath, model, output: `Transcript: ${text}` };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  }
};
