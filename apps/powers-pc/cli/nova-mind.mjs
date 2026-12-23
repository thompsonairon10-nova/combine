#!/usr/bin/env node
/**
 * SisterMind — durable, cross-session memory for PC Nova.
 *
 * Three layers, all plain JSON/Markdown under ~/.nova-cli/memory:
 *   1. current-session.json  the live conversation (turns + timestamps)
 *   2. sessions.jsonl        every finished session, one record per line
 *   3. facts.json            long-term remembered keys
 *
 * On boot `beginSession()` archives the previous session and returns a
 * spoken-style recap ("last session we were doing X, you last asked Y").
 * The same digest is mirrored into ~/.nova-cli/shared_brain and pushed
 * to the phone as /sdcard/Nova/brain/memory.json, so PC and phone Nova
 * read one memory rather than two.
 */
import {
  existsSync, mkdirSync, readFileSync, writeFileSync, appendFileSync, readdirSync, renameSync, statSync,
  openSync, closeSync, unlinkSync, linkSync,
} from 'node:fs';
import { join, dirname } from 'node:path';
import { homedir } from 'node:os';
import { execFile } from 'node:child_process';
import { randomBytes, createCipheriv, createDecipheriv } from 'node:crypto';
import { fileURLToPath } from 'node:url';

const STORE = process.env.NOVA_LINK_HOME || join(homedir(), '.nova-cli');
const MEM = join(STORE, 'memory');
const NOTES = join(MEM, 'notes');
const BRAIN = join(STORE, 'shared_brain');
const JOURNAL_DIR = join(STORE, 'journal');
const REPO_ROOT = dirname(fileURLToPath(import.meta.url));
const GOVERNING_DOCS = ['SOUL.md', 'AUTHORITY.md', 'WORK_LOOP.md', 'SECURITY.md'];
for (const dir of [MEM, NOTES, BRAIN, JOURNAL_DIR]) mkdirSync(dir, { recursive: true });

const CURRENT = join(MEM, 'current-session.json');
const LAST = join(MEM, 'last-session.json');
const SESSIONS = join(MEM, 'sessions.jsonl');
const FACTS = join(MEM, 'facts.json');
const VAULT_FILE = join(MEM, 'vault.json');
const VAULT_KEY_FILE = join(STORE, '.vault-key');
const NOTE_INDEX = join(NOTES, 'index.json');
const SHARED = join(BRAIN, 'shared-memory.json');
const MAX_TURNS = 100000; // full session log kept on disk; token budget trims only what is sent to the model
const MAX_TURN_CHARS = 4000;

const nowISO = () => new Date().toISOString();

function redactJournalText(value, maxChars = 400) {
  return String(value ?? '')
    .replace(/(authorization\s*[:=]\s*(?:bearer|basic)\s+)[^\s"']+/gi, '$1[redacted]')
    .replace(/((?:api[_-]?key|access[_-]?token|auth[_-]?token|token|password|passwd|secret|client[_-]?secret)\s*[:=]\s*)[^\s"',}]+/gi, '$1[redacted]')
    .replace(/\b(?:sk|rk|pk)-[A-Za-z0-9_-]{8,}\b/g, '[redacted]')
    .replace(/\b(?:ghp|github_pat)_[A-Za-z0-9_]{8,}\b/g, '[redacted]')
    .replace(/\bBearer\s+[A-Za-z0-9._~+\-/]{8,}/g, 'Bearer [redacted]')
    .slice(0, maxChars);
}

function sanitizeJournalValue(value, key = '', depth = 0) {
  if (/key|token|secret|password|passwd|credential|authorization/i.test(key)) return '[redacted]';
  // ADB diagnostics are deliberately kept out of chat, but the owner still
  // needs the bounded raw diagnostic in the local action journal.
  if (key === 'details' && typeof value === 'string') return redactJournalText(value, 60_000);
  if (typeof value === 'string') return redactJournalText(value);
  if (value === null || typeof value === 'number' || typeof value === 'boolean') return value;
  if (depth >= 4) return undefined;
  if (Array.isArray(value)) return value.slice(0, 20).map(v => sanitizeJournalValue(v, key, depth + 1));
  if (value && typeof value === 'object') {
    const out = {};
    for (const [k, v] of Object.entries(value).slice(0, 40)) {
      const sanitized = sanitizeJournalValue(v, k, depth + 1);
      if (sanitized !== undefined) out[k] = sanitized;
    }
    return out;
  }
  return undefined;
}

// Root daemons and the user CLI share ~/.nova-cli, so journal files are
// per-uid: root writes *-0.jsonl, the owner CLI writes *-501.jsonl, and
// neither is blocked by the other's file ownership.
const JOURNAL_UID = (() => { try { return process.getuid?.() ?? 'w'; } catch { return 'w'; } })();

/** Append one redacted execution-journal event (JSONL under ~/.nova-cli/journal). */
function journal(event = {}) {
  try {
    mkdirSync(JOURNAL_DIR, { recursive: true });
    const ts = nowISO();
    const entry = { ts, ...(sanitizeJournalValue(event && typeof event === 'object' ? event : {}) || {}) };
    if (!entry.ts) entry.ts = ts;
    const file = join(JOURNAL_DIR, `${entry.ts.slice(0, 10)}-${JOURNAL_UID}.jsonl`);
    appendFileSync(file, JSON.stringify(entry) + '\n', 'utf8');
    return { ok: true, file, entry };
  } catch (e) {
    return { ok: false, error: e?.message || String(e) };
  }
}

function journalRecent(limit = 20) {
  const max = Math.max(1, Math.min(200, Number(limit) || 20));
  try {
    const day = nowISO().slice(0, 10);
    const names = readdirSync(JOURNAL_DIR)
      .filter(n => n === `${day}.jsonl` || (n.startsWith(`${day}-`) && n.endsWith('.jsonl')))
      .sort();
    const entries = [];
    for (const name of names) {
      for (const line of readFileSync(join(JOURNAL_DIR, name), 'utf8').split('\n').filter(Boolean)) {
        try { entries.push(JSON.parse(line)); } catch { /* skip malformed line */ }
      }
    }
    entries.sort((a, b) => String(a.ts || '').localeCompare(String(b.ts || '')));
    const recent = entries.slice(-max);
    return { ok: true, count: recent.length, entries: recent, output: recent.map(e => JSON.stringify(e)).join('\n') || '(journal empty)' };
  } catch (e) {
    return { ok: false, error: e?.message || String(e), entries: [] };
  }
}

const governingCache = new Map();

function governingExcerpt(fileName) {
  const file = join(REPO_ROOT, fileName);
  try {
    const st = statSync(file);
    const cached = governingCache.get(fileName);
    if (cached && cached.mtimeMs === st.mtimeMs && cached.size === st.size) return cached.text;
    const raw = readFileSync(file, 'utf8').replace(/\r\n/g, '\n');
    const marked = raw.match(/<!-- runtime-excerpt:start -->\n([\s\S]*?)\n<!-- runtime-excerpt:end -->/);
    const text = (marked ? marked[1] : raw).trim();
    governingCache.set(fileName, { mtimeMs: st.mtimeMs, size: st.size, text });
    return text;
  } catch {
    return '';
  }
}

/** Load capped governing-doc excerpts for prompt context; mtime-reloaded, absent docs are skipped. */
function governingContext({ maxChars = 7000 } = {}) {
  const totalCap = Math.max(1000, Number(maxChars) || 7000);
  const perDoc = Math.max(600, Math.floor(totalCap / GOVERNING_DOCS.length));
  const parts = [];
  const loaded = [];
  for (const name of GOVERNING_DOCS) {
    const excerpt = governingExcerpt(name);
    if (!excerpt) continue;
    loaded.push(name);
    parts.push(`## ${name}\n${excerpt.slice(0, perDoc)}`);
  }
  const text = parts.join('\n\n').slice(0, totalCap);
  return { ok: true, loaded, chars: text.length, text, output: text };
}

// Incremental read cache (Phase 3 perf): parsed JSON is reused while the
// file's size/mtime/ctime stamp is unchanged — exact invalidation, no TTL.
const jsonCache = new Map();
function readJson(file, fallback) {
  try {
    const st = statSync(file);
    const key = `${st.size}:${st.mtimeMs}:${st.ctimeMs}`;
    const hit = jsonCache.get(file);
    if (hit && hit.key === key) return hit.value;
    const value = JSON.parse(readFileSync(file, 'utf8'));
    jsonCache.set(file, { key, value });
    return value;
  } catch { return fallback; }
}
// sessions.jsonl is append-only: parsed rows are reused until the file changes.
let sessionsCache = null;
function sessionsRead() {
  try {
    const st = statSync(SESSIONS);
    const key = `${st.size}:${st.mtimeMs}:${st.ctimeMs}`;
    if (sessionsCache && sessionsCache.key === key) return sessionsCache.value;
    const value = readFileSync(SESSIONS, 'utf8').split('\n').filter(Boolean).map(l => { try { return JSON.parse(l); } catch { return null; } }).filter(Boolean);
    sessionsCache = { key, value };
    return value;
  } catch { return []; }
}
function writeJson(file, value) {
  mkdirSync(dirname(file), { recursive: true });
  const tmp = file + '.' + process.pid + '.' + Date.now() + '.tmp'; // unique: concurrent writers never share a tmp
  writeFileSync(tmp, JSON.stringify(value, null, 2), 'utf8');
  renameSync(tmp, file);
}

/** Cross-process store lock (Phase 4): an exclusive lock file beside the
 *  memory store so read-modify-write cycles (facts, notes index, experience
 *  log) from the CLI, worker and UI processes never lose each other's update.
 *  Only reclaim locks when the owner process is known to have exited. */
export function withStoreLock(name, fn, { timeoutMs = 15000 } = {}) {
  const lock = join(MEM, `.${String(name).replace(/[^a-z0-9_-]/gi, '_')}.lock`);
  try { mkdirSync(MEM, { recursive: true }); } catch {}
  const deadline = Date.now() + timeoutMs;
  let held = false;
  const tmp = lock + '.' + process.pid + '.' + Date.now() + '.tmp';
  while (!held) {
    // Atomic create-with-content: write the pid to a private file, then hard-link
    // it into place. The lock file therefore NEVER exists empty — a concurrent
    // reader can always see the owner pid (no empty-lock steal race).
    try {
      writeFileSync(tmp, String(process.pid), { mode: 0o600, flag: 'wx' });
      try { linkSync(tmp, lock); held = true; }
      catch (e) { if (e?.code !== 'EEXIST') throw e; }
    } finally { try { unlinkSync(tmp); } catch {} }
    if (held) break;
    let stale = false;
    try {
      const owner = Number(readFileSync(lock, 'utf8').trim());
      if (Number.isSafeInteger(owner) && owner > 0 && owner !== process.pid) {
        try { process.kill(owner, 0); } catch (err) { stale = err?.code === 'ESRCH'; }
      }
    } catch (err) {
      // A release between link and read is normal. Never unlink a successor.
      if (err?.code !== 'ENOENT') throw err;
    }
    if (stale) {
      try { unlinkSync(lock); } catch (err) { if (err?.code !== 'ENOENT') throw err; }
    }
    if (Date.now() > deadline) throw new Error('memory store is busy (lock timeout)');
    Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 6);
  }
  try { return fn(); }
  finally { try { unlinkSync(lock); } catch {} }
}
function clean(text, max = MAX_TURN_CHARS) {
  const s = String(text ?? '').replace(/\r\n/g, '\n').trim();
  return s.length <= max ? s : `${s.slice(0, max)}\n…[${s.length - max} chars trimmed]`;
}
function slug(text) {
  return String(text || 'note').toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 60) || 'note';
}
function adbBinary() {
  const candidates = [
    process.env.ADB,
    join(homedir(), 'platform-tools', 'adb'),
    join(STORE, 'platform-tools', 'adb'),
    join(STORE, 'platform-tools', 'adb.exe'),
    join(STORE, 'platform-tools', 'platform-tools', 'adb.exe'),
    join(homedir(), 'AppData', 'Local', 'Android', 'Sdk', 'platform-tools', 'adb.exe'),
    'C:\\platform-tools\\adb.exe',
  ].filter(Boolean);
  return candidates.find(p => existsSync(p)) || 'adb';
}
function adb(args, { timeout = 25_000 } = {}) {
  return new Promise(resolve => {
    execFile(adbBinary(), args, { timeout, windowsHide: true, encoding: 'utf8' }, (err, stdout, stderr) => {
      resolve({ ok: !err, output: String(err ? (stderr || stdout || err.message) : stdout || '').trim() });
    });
  });
}

function sessionRead() { return readJson(CURRENT, null); }
function factsRead() {
  const f = readJson(FACTS, {});
  return f && typeof f === 'object' && !Array.isArray(f) ? f : {};
}
function notesIndex() {
  const idx = readJson(NOTE_INDEX, []);
  return Array.isArray(idx) ? idx : [];
}

/** Human-readable recap of the session immediately before this one. */
function recapText(limit = 6) {
  const last = readJson(LAST, null);
  const facts = factsRead();
  const lines = [];
  if (last) {
    const started = last.startedISO ? new Date(last.startedISO).toLocaleString() : 'a previous session';
    lines.push(`Last session: ${started} · ${last.turnCount || 0} turns`);
    if (last.title) lines.push(`We were working on: ${last.title}`);
    if (last.lastUser) lines.push(`You last asked: ${last.lastUser}`);
    if (last.lastAssistant) lines.push(`I answered: ${last.lastAssistant}`);
    if (Array.isArray(last.openItems) && last.openItems.length) {
      lines.push(`Open items: ${last.openItems.slice(0, limit).join(' | ')}`);
    }
  } else {
    lines.push('No earlier session is on record yet — this is the first one I will remember.');
  }
  const recent = Object.entries(facts)
    .sort((a, b) => String(b[1]?.ts || b[1]?.updatedISO || '').localeCompare(String(a[1]?.ts || a[1]?.updatedISO || '')))
    .slice(0, limit);
  if (recent.length) {
    lines.push(`Remembered: ${recent.map(([k, v]) => {
      const val = v?.value;
      const shown = typeof val === 'string' ? val.slice(0, 100) : (val === undefined ? '(empty)' : String(JSON.stringify(val)).slice(0, 100));
      return `${k}=${shown}`;
    }).join(' | ')}`);
  }
  return lines.join('\n');
}

function summarize(session) {
  const turns = Array.isArray(session.turns) ? session.turns : [];
  const userTurns = turns.filter(t => t && t.role === 'user').map(t => typeof t.text === 'string' ? t.text : '').filter(Boolean);
  const assistantTurns = turns.filter(t => t && t.role === 'assistant').map(t => typeof t.text === 'string' ? t.text : '').filter(Boolean);
  const title = (userTurns[0] || 'Untitled session').replace(/\s+/g, ' ').slice(0, 140);
  const openItems = userTurns
    .filter(t => /\b(?:todo|next|remember|don'?t forget|need to|still|fix|build|install|test|add|make)\b/i.test(t))
    .slice(-6)
    .map(t => t.replace(/\s+/g, ' ').slice(0, 160));
  const stop = new Set('the a an and or but if then than that this these those to of in on for with from by is are was were be been being it its i you we they he she my your our their me us them do does did can could should would will just about into over after before more most very really want need have has had get got make made'.split(' '));
  const freq = new Map();
  for (const t of userTurns) {
    for (const w of String(t).toLowerCase().match(/[a-z][a-z0-9-]{2,}/g) || []) {
      if (stop.has(w)) continue;
      freq.set(w, (freq.get(w) || 0) + 1);
    }
  }
  const topics = [...freq.entries()].sort((a, b) => b[1] - a[1]).slice(0, 10).map(([w]) => w);
  return {
    id: session.id,
    startedISO: session.startedISO,
    endedISO: nowISO(),
    title,
    turnCount: turns.length,
    topics,
    openItems,
    lastUser: clean(userTurns.at(-1) || '', 500),
    lastAssistant: clean(assistantTurns.at(-1) || '', 500),
  };
}

function archiveCurrent() {
  const session = sessionRead();
  if (!session || !Array.isArray(session.turns) || !session.turns.length) return null;
  const summary = summarize(session);
  appendFileSync(SESSIONS, JSON.stringify(summary) + '\n', 'utf8');
  writeJson(LAST, summary);
  try { writeJson(join(MEM, `session-${session.id}.json`), session); } catch { /* best effort */ }
  return summary;
}

/** Start a fresh session, archiving the previous one. Returns the recap. */
function beginSession({ label = '' } = {}) {
  archiveCurrent();
  const session = {
    id: `ses-${Date.now().toString(36)}-${randomBytes(3).toString('hex')}`,
    startedISO: nowISO(),
    lastSeenISO: nowISO(),
    label: String(label || ''),
    host: 'pc',
    turns: [],
  };
  writeJson(CURRENT, session);
  importFromPhone().catch(() => {});
  syncToPhone().catch(() => {});
  return { ok: true, sessionId: session.id, recap: recapText() };
}

/** Append one turn to the live session and keep the shared digest fresh. */
function recordTurn(role, text, meta = {}) {
  const session = sessionRead();
  if (!session) return { ok: false, error: 'No live session; call beginSession first.' };
  const body = clean(text);
  if (!body) return { ok: true, skipped: true };
  session.turns.push({ ts: nowISO(), role: String(role || 'user'), text: body, ...(meta && Object.keys(meta).length ? { meta } : {}) });
  if (session.turns.length > MAX_TURNS) session.turns = session.turns.slice(-MAX_TURNS);
  session.lastSeenISO = nowISO();
  writeJson(CURRENT, session);
  return { ok: true, turns: session.turns.length };
}

/** Close the live session and write its durable summary. */
function endSession() {
  const summary = archiveCurrent();
  if (summary) {
    writeJson(CURRENT, { ...(sessionRead() || {}), endedISO: summary.endedISO, turns: [] });
    syncToPhone().catch(() => {});
  }
  return { ok: true, summary };
}

/** Recap for display or for the model. */
function recap() {
  const live = sessionRead();
  const lines = [recapText()];
  if (live?.turns?.length) lines.push(`This session so far: ${live.turns.length} turns.`);
  return { ok: true, output: lines.join('\n') };
}

/** Store a durable fact (key -> value). */
function remember(key, value, { tags = [], source = 'pc' } = {}) {
  const k = String(key || '').trim();
  if (!k) return { ok: false, error: 'remember needs a key.' };
  withStoreLock('facts', () => {
    const facts = factsRead();
    facts[k] = {
      value,
      tags: Array.isArray(tags) ? tags : [tags].filter(Boolean),
      source,
      ts: nowISO(),
    };
    writeJson(FACTS, facts);
  });
  syncToPhone().catch(() => {});
  return { ok: true, key: k, output: `Remembered "${k}".` };
}

/** Fuzzy recall over facts, sessions, and notes. */
function search(query, { limit = 20 } = {}) {
  const needle = String(query || '').trim().toLowerCase();
  if (!needle) return { ok: false, error: 'search needs a query.' };
  const hits = [];
  const facts = factsRead();
  for (const [key, rec] of Object.entries(facts)) {
    const hay = `${key} ${typeof rec.value === 'string' ? rec.value : JSON.stringify(rec.value)} ${(rec.tags || []).join(' ')}`.toLowerCase();
    if (hay.includes(needle)) hits.push({ kind: 'fact', key, value: rec.value, ts: rec.ts });
  }
  let sessions = [];
  try {
    sessions = sessionsRead();
  } catch { /* no sessions yet */ }
  for (const s of sessions) {
    const hay = `${s.title} ${(s.topics || []).join(' ')} ${s.lastUser} ${(s.openItems || []).join(' ')}`.toLowerCase();
    if (hay.includes(needle)) hits.push({ kind: 'session', id: s.id, title: s.title, startedISO: s.startedISO, topics: s.topics });
  }
  for (const n of notesIndex()) {
    const hay = `${n.title} ${(n.tags || []).join(' ')} ${n.preview || ''}`.toLowerCase();
    if (hay.includes(needle)) hits.push({ kind: 'note', id: n.id, title: n.title, createdISO: n.createdISO, url: n.url });
  }
  return { ok: true, count: hits.length, hits: hits.slice(0, Math.max(1, Number(limit) || 20)) };
}

function recall(query) {
  if (!query) {
    const facts = factsRead();
    return { ok: true, output: Object.keys(facts).length ? Object.entries(facts).map(([k, v]) => `${k}: ${typeof v.value === 'string' ? v.value : JSON.stringify(v.value)}`).join('\n') : '(no facts remembered yet)' };
  }
  const found = search(query);
  if (!found.ok) return found;
  if (!found.count) return { ok: true, output: `Nothing in memory matches "${query}".` };
  const lines = found.hits.map(h => h.kind === 'fact'
    ? `fact · ${h.key}: ${typeof h.value === 'string' ? h.value : JSON.stringify(h.value)}`
    : h.kind === 'session'
      ? `session · ${h.startedISO} · ${h.title}`
      : `note · ${h.title}${h.url ? ` · ${h.url}` : ''} (${h.id})`);
  return { ok: true, output: lines.join('\n') };
}

function forget(key) {
  const k = String(key || '').trim();
  let existed = false;
  withStoreLock('facts', () => {
    const facts = factsRead();
    if (!k || !Object.hasOwn(facts, k)) return;
    delete facts[k];
    writeJson(FACTS, facts);
    existed = true;
  });
  if (!existed) return { ok: false, error: `No fact named "${k}".` };
  syncToPhone().catch(() => {});
  return { ok: true, output: `Forgot "${k}".` };
}

/** Save a knowledge note (used by full-page reads, videos, learning). */
function note(title, body, { url = '', tags = [], source = 'pc' } = {}) {
  const id = `${Date.now().toString(36)}-${slug(title)}`;
  const file = join(NOTES, `${id}.md`);
  const text = String(body ?? '');
  writeFileSync(file, `# ${title}\n\n- created: ${nowISO()}\n${url ? `- url: ${url}\n` : ''}- source: ${source}\n- tags: ${(Array.isArray(tags) ? tags : [tags]).filter(Boolean).join(', ')}\n\n${text}\n`, 'utf8');
  withStoreLock('notes', () => {
    const index = notesIndex();
    index.unshift({
      id,
      title: String(title || 'note').slice(0, 200),
      file,
      url,
      tags: Array.isArray(tags) ? tags : [tags].filter(Boolean),
      source,
      createdISO: nowISO(),
      bytes: Buffer.byteLength(text),
      preview: text.replace(/\s+/g, ' ').slice(0, 240),
    });
    writeJson(NOTE_INDEX, index.slice(0, 2000));
  });
  syncToPhone().catch(() => {});
  return { ok: true, id, file, output: `Saved note "${title}" (${Buffer.byteLength(text)} bytes) → ${file}` };
}

function notes({ limit = 30 } = {}) {
  const index = notesIndex();
  if (!index.length) return { ok: true, output: '(no notes yet)' };
  return {
    ok: true,
    output: index.slice(0, Math.max(1, Number(limit) || 30))
      .map(n => `${n.id} · ${n.title}${n.url ? ` · ${n.url}` : ''} (${n.bytes} B)`)
      .join('\n'),
  };
}

function readNote(id) {
  const n = notesIndex().find(x => x.id === String(id || '') || x.title === String(id || ''));
  if (!n) return { ok: false, error: `No note "${id}".` };
  try { return { ok: true, output: readFileSync(n.file, 'utf8') }; }
  catch (e) { return { ok: false, error: e.message }; }
}

/** The compact object mirrored to the shared brain / phone. */
function digest() {
  const last = readJson(LAST, null);
  const facts = factsRead();
  const factList = Object.entries(facts).slice(-100).map(([k, v]) => ({ key: k, value: v.value, tags: v.tags || [], ts: v.ts }));
  let experience = [];
  try {
    const lines = readFileSync(join(MEM, 'experience.jsonl'), 'utf8').split('\n').filter(Boolean).slice(-20);
    experience = lines.map((l) => {
      try {
        const r = JSON.parse(l);
        return { ts: r.ts || '', outcome: r.outcome || '', task: String(r.task || '').slice(0, 240), evidence: String(r.evidence || '').slice(0, 300), lesson: String(r.lesson || '').slice(0, 300) };
      } catch { return null; }
    }).filter(Boolean);
  } catch {}
  return {
    updatedISO: nowISO(),
    host: 'pc',
    lastSession: last,
    recap: recapText(10),
    facts: factList,
    notes: notesIndex().slice(0, 60).map(n => ({ id: n.id, title: n.title, url: n.url, tags: n.tags, createdISO: n.createdISO })),
    openItems: last?.openItems || [],
    experience,
  };
}

/** Write the digest to the shared brain and push it to the phone. */
async function syncToPhone() {
  const payload = digest();
  const shared = readJson(SHARED, {});
  const stamp = payload.updatedISO;
  Object.assign(shared, {
    mind_digest: { value: payload, ts: stamp },
    mind_last_session: { value: payload.lastSession, ts: stamp },
    mind_facts: { value: payload.facts, ts: stamp },
    mind_notes: { value: payload.notes, ts: stamp },
  });
  writeJson(SHARED, shared);
  const mirror = join(MEM, 'shared-memory.json');
  writeJson(mirror, payload);
  const mk = await adb(['shell', 'mkdir', '-p', '/sdcard/Nova/brain']);
  if (!mk.ok) {
    // ADB is often unavailable when the phone is away from USB. The
    // authenticated stream link can carry the same digest as a real
    // phone-memory job; phone Nova stores it in /sdcard/Nova/brain.
    try {
      const { SisterPhoneBridge } = await import('./nova-phone-bridge.mjs');
      const sent = await SisterPhoneBridge.pushMemory(payload, { wait: false });
      if (sent.ok) {
        return {
          ok: true,
          pushed: false,
          linked: true,
          id: sent.id,
          output: `Shared memory written locally; phone-memory job queued on the live link (${sent.id || 'pending'}).`,
        };
      }
      return { ok: true, pushed: false, linked: false, output: `Shared memory written locally; ADB push skipped (${mk.output || 'adb unavailable'}) and link push failed: ${sent.error || 'unknown error'}.` };
    } catch (e) {
      return { ok: true, pushed: false, linked: false, output: `Shared memory written locally; ADB push skipped (${mk.output || 'adb unavailable'}) and link push failed: ${e.message}.` };
    }
  }
  const push = await adb(['push', mirror, '/sdcard/Nova/brain/memory.json']);
  return { ok: true, pushed: push.ok, output: push.ok ? 'Shared memory written locally and pushed to the phone.' : `Local memory written; phone push failed: ${push.output}` };
}

/** Merge a memory file the phone wrote / carries. */
async function importFromPhone() {
  // Concurrent pulls must never share a destination or hold a lock during I/O.
  mkdirSync(MEM, { recursive: true });
  const tmp = join(MEM, '.phone-' + randomBytes(16).toString('hex') + '.tmp');
  try {
    const pull = await adb(['pull', '/sdcard/Nova/brain/memory.json', tmp]);
    if (!pull.ok || !existsSync(tmp)) return { ok: false, imported: 0, output: pull.output || 'No phone memory file to import.' };
    let remote;
    try { remote = JSON.parse(readFileSync(tmp, 'utf8')); } catch {}
    if (!remote) return { ok: false, imported: 0, output: 'Phone memory file was not valid JSON.' };
    return withStoreLock('facts', () => {
      renameSync(tmp, join(MEM, 'phone-memory.json'));
      const facts = factsRead();
      let imported = 0;
      const list = Array.isArray(remote.facts) ? remote.facts : Array.isArray(remote.mind_facts?.value) ? remote.mind_facts.value : [];
      for (const item of list) {
        if (!item?.key) continue;
        const existing = facts[item.key];
        if (!existing || String(existing.ts || '') < String(item.ts || '')) {
          facts[item.key] = { value: item.value, tags: item.tags || [], source: 'phone', ts: item.ts || nowISO() };
          imported += 1;
        }
      }
      if (imported) writeJson(FACTS, facts);
      return { ok: true, imported, output: `Imported ${imported} phone fact(s).` };
    });
  } finally {
    try { unlinkSync(tmp); } catch (err) { if (err?.code !== 'ENOENT') throw err; }
  }
}

function stats() {
  const facts = factsRead();
  let sessions = 0;
  try { sessions = readFileSync(SESSIONS, 'utf8').split('\n').filter(Boolean).length; } catch { /* none */ }
  const index = notesIndex();
  const last = readJson(LAST, null);
  return {
    ok: true,
    sessions,
    facts: Object.keys(facts).length,
    notes: index.length,
    lastSession: last?.startedISO || null,
    output: `${sessions} archived session(s) · ${Object.keys(facts).length} fact(s) · ${index.length} note(s) · last session ${last?.startedISO || 'none'}\nMemory: ${MEM}`,
  };
}

function liveSession() {
  const s = sessionRead();
  if (!s) return { ok: false, error: 'No live session.' };
  return { ok: true, output: `Session ${s.id} · ${s.turns?.length || 0} turns · started ${s.startedISO}` };
}

// ---------- vault: encrypted-at-rest codes/secrets (AES-256-GCM) ----------
// The key lives in its own 600-mode file beside the vault; the vault file
// alone (copied/shared) reveals nothing. Entries survive restarts and
// shutdowns — every write is atomic via writeJson above.

function vaultKey() {
  let key = null;
  try { const raw = readFileSync(VAULT_KEY_FILE, 'utf8').trim(); if (raw) key = Buffer.from(raw, 'base64'); } catch {}
  if (!key || key.length !== 32) {
    key = randomBytes(32);
    writeFileSync(VAULT_KEY_FILE, key.toString('base64') + '\n', { mode: 0o600 });
  }
  return key;
}

function vaultRead() {
  const v = readJson(VAULT_FILE, null);
  return v && v.entries && typeof v.entries === 'object' ? v : { version: 1, entries: {} };
}

function vaultStore(name, secret) {
  const n = String(name || '').trim().toLowerCase();
  const s = String(secret ?? '');
  if (!n) return { ok: false, error: 'vault store needs a name.' };
  if (!s) return { ok: false, error: 'vault store needs a value.' };
  const iv = randomBytes(12);
  const cipher = createCipheriv('aes-256-gcm', vaultKey(), iv);
  cipher.setAAD(Buffer.from(n, 'utf8'));
  const data = Buffer.concat([cipher.update(s, 'utf8'), cipher.final()]);
  const v = vaultRead();
  v.entries[n] = { iv: iv.toString('base64'), tag: cipher.getAuthTag().toString('base64'), data: data.toString('base64'), ts: nowISO() };
  writeJson(VAULT_FILE, v);
  return { ok: true, name: n, output: `Stored in vault as "${n}" (encrypted at rest, survives restarts).` };
}

function vaultRecall(name) {
  const n = String(name || '').trim().toLowerCase();
  if (!n) return { ok: false, error: 'vault recall needs a name.' };
  const e = vaultRead().entries[n];
  if (!e) return { ok: false, error: `No vault entry named "${n}".` };
  try {
    const decipher = createDecipheriv('aes-256-gcm', vaultKey(), Buffer.from(e.iv, 'base64'));
    decipher.setAAD(Buffer.from(n, 'utf8'));
    decipher.setAuthTag(Buffer.from(e.tag, 'base64'));
    const value = Buffer.concat([decipher.update(Buffer.from(e.data, 'base64')), decipher.final()]).toString('utf8');
    return { ok: true, name: n, value };
  } catch {
    return { ok: false, error: 'Vault entry could not be decrypted (key changed or file damaged).' };
  }
}

function vaultList() {
  const names = Object.keys(vaultRead().entries).sort();
  return { ok: true, names, output: names.length ? `Vault entries: ${names.join(', ')}` : 'Vault is empty.' };
}

function vaultDelete(name) {
  const n = String(name || '').trim().toLowerCase();
  if (!n) return { ok: false, error: 'vault delete needs a name.' };
  const v = vaultRead();
  if (!v.entries[n]) return { ok: false, error: `No vault entry named "${n}".` };
  delete v.entries[n];
  writeJson(VAULT_FILE, v);
  return { ok: true, name: n, output: `Deleted vault entry "${n}".` };
}

/** Guarantee a live session exists (MCP/one-shot paths never call beginSession). */
function ensureSession(label = '') {
  const existing = sessionRead();
  if (existing && Array.isArray(existing.turns)) return { ok: true, existed: true, sessionId: existing.id };
  return beginSession({ label });
}

export const SisterMind = {
  beginSession, recordTurn, endSession, recap, liveSession, ensureSession,
  governingContext, journal, journalRecent,
  vaultStore, vaultRecall, vaultList, vaultDelete,
  remember, recall, forget, search,
  note, notes, readNote,
  digest, syncToPhone, importFromPhone, stats,
  paths: { MEM, NOTES, BRAIN, JOURNAL_DIR, REPO_ROOT, CURRENT, LAST, SESSIONS, FACTS, SHARED },
};
