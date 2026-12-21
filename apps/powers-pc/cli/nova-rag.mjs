// Adaptive Intelligence Engine — Phase A retrieval (owner 2026-12-14).
// Hybrid RAG: BM25 exact search over chunked Obsidian vault + skills +
// shared memory + experience log, fused with SisterMind fuzzy recall
// (Reciprocal Rank Fusion). Pure JS — no downloads, no API calls.
// The index lives on this Mac only; the phone asks through the link.
// Credentials are hard-excluded: secret-bearing files are never chunked.
import { readFileSync, readdirSync, statSync, existsSync, appendFileSync, mkdirSync, writeFileSync, renameSync } from 'node:fs';
import { join, dirname, basename, relative } from 'node:path';
import { homedir } from 'node:os';
import { createHash } from 'node:crypto';
import { fileURLToPath } from 'node:url';
import { SisterMind, withStoreLock } from './nova-mind.mjs';
import { SisterTools } from './nova-tools.mjs';

const HOME = homedir();
const CLI_DIR = dirname(fileURLToPath(import.meta.url));
const STORE = join(HOME, '.nova-cli');
const VAULT = join(HOME, 'NovaVault');
const EXPERIENCE_FILE = join(STORE, 'memory', 'experience.jsonl');
// Persistent-memory hygiene (Phase 2 stability): the experience log is a
// bounded corpus. An identical record (content, ts ignored) inside the
// recent window is not written again; when the log grows past the cap the
// oldest rows are dropped so storage cannot grow without bound.
const EXPERIENCE_MAX_ROWS = 2000;
const EXPERIENCE_KEEP_ROWS = 1500;
const EXPERIENCE_DEDUPE_WINDOW = 200;

const EXCLUDE_NAMES = new Set(['.env', 'vault.json', 'config.json', 'nova-link-ledger.json', '.vault-key', 'term-token.txt']);
const EXCLUDE_DIRS = new Set(['.obsidian', '.git', 'node_modules', 'account-archives']);
const MAX_CHUNK = 1600;

function excludedFile(file) {
  const b = basename(file).toLowerCase();
  return EXCLUDE_NAMES.has(b) || b.endsWith('.env') || /(?:^|[._-])(secret|secrets|credentials|tokens|passwords|private-key)(?:[._-]|$)/i.test(b);
}

function redact(s) {
  const t = String(s || '');
  try { return SisterTools._redact(t); } catch { return t.replace(/sk-or-v1-[0-9a-f]{8,}/gi, '[redacted]').replace(/sk_[A-Za-z0-9]{8,}/g, '[redacted]'); }
}

function tokenize(text) {
  return String(text || '').toLowerCase().match(/[a-z0-9_]{2,}/g) || [];
}

function chunkMarkdown(text, source) {
  const chunks = [];
  let title = basename(source);
  let buf = '';
  const flush = () => {
    const t = buf.trim();
    if (t.length >= 40) chunks.push({ source, title, text: t });
    buf = '';
  };
  for (const line of String(text || '').split('\n')) {
    const h = line.match(/^(#{1,4})\s+(.+)/);
    if (h && buf.trim().length >= 40) { flush(); title = h[2].trim(); }
    else if (h) { title = h[2].trim(); }
    buf += line + '\n';
    if (buf.length > MAX_CHUNK) flush();
  }
  flush();
  return chunks;
}

function walkMd(dir, { recursive = true, maxFiles = 1500, cap = { n: 0 } } = {}, out = []) {
  let entries = [];
  try { entries = readdirSync(dir, { withFileTypes: true }); } catch { return out; }
  for (const e of entries) {
    if (cap.n >= maxFiles) break;
    const p = join(dir, e.name);
    if (e.isDirectory()) {
      if (recursive && !EXCLUDE_DIRS.has(e.name)) walkMd(p, { recursive, maxFiles, cap }, out);
    } else if (e.isFile() && e.name.toLowerCase().endsWith('.md') && !excludedFile(p)) {
      out.push(p); cap.n++;
    }
  }
  return out;
}

function relSource(p) {
  return relative(HOME, p);
}

// Reuse unchanged Markdown chunks when the corpus changes.
const fileChunks = new Map();
function fileStamp(p) {
  try {
    const st = statSync(p);
    return [p, st.size, st.mtimeMs, st.ctimeMs].join('\0');
  } catch { return ''; }
}

function buildCorpus() {
  const seen = new Set();
  const chunks = [];
  const files = [];
  const addFile = (p) => {
    if (seen.has(p) || excludedFile(p)) return;
    seen.add(p);
    files.push(p);
    const stamp = fileStamp(p);
    let cached = fileChunks.get(p);
    if (!cached || cached.stamp !== stamp) {
      let text = '';
      try { text = readFileSync(p, 'utf8'); } catch { return; }
      // Tokenize once per file change (was re-tokenized on every corpus rebuild).
      cached = { stamp, chunks: chunkMarkdown(redact(text), relSource(p)).map(c => {
        const tokens = tokenize(c.text + ' ' + c.title);
        const tf = new Map();
        for (const tok of tokens) tf.set(tok, (tf.get(tok) || 0) + 1);
        return { source: c.source, title: c.title, text: c.text, tokens, tf, uniq: [...tf.keys()], dl: tokens.length };
      }) };
      fileChunks.set(p, cached);
    }
    // Ranking annotations are per-corpus; the token map is immutable and shared.
    chunks.push(...cached.chunks.map(c => ({ ...c })));
  };
  for (const f of walkMd(join(VAULT, 'Nova'))) addFile(f);
  for (const f of walkMd(join(VAULT, 'Powers'))) addFile(f);
  for (const f of walkMd(join(VAULT, 'repos'))) addFile(f);
  for (const f of walkMd(VAULT, { recursive: false })) addFile(f);
  for (const f of walkMd(join(HOME, 'skills'), { recursive: false })) addFile(f);
  for (const f of walkMd(join(STORE, 'memory', 'notes'))) addFile(f);
  const soul = join(CLI_DIR, 'SOUL.md');
  if (existsSync(soul)) addFile(soul);
  // Semantic memory: one chunk per fact.
  try {
    const facts = JSON.parse(readFileSync(join(STORE, 'memory', 'facts.json'), 'utf8'));
    for (const [k, v] of Object.entries(facts)) {
      if (/(?:key|token|secret|password|credential|authorization)/i.test(k)) continue;
      const val = redact(v && typeof v.value === 'string' ? v.value : JSON.stringify(v?.value ?? v ?? ''));
      const tags = Array.isArray(v?.tags) ? redact(' ' + v.tags.join(' ')) : '';
      chunks.push({ source: '.nova-cli/memory/facts.json', title: k, text: `${k}: ${val}${tags}` });
    }
  } catch {}
  // Experience memory: one chunk per record (successes + failures).
  try {
    for (const line of readFileSync(EXPERIENCE_FILE, 'utf8').split('\n').filter(Boolean)) {
      try {
        const r = JSON.parse(line);
        chunks.push({
          source: '.nova-cli/memory/experience.jsonl',
          title: redact(`${r.outcome || 'experience'} · ${String(r.task || '').slice(0, 80)}`),
          text: redact(`outcome=${r.outcome || ''} task=${r.task || ''} method=${r.method || ''} evidence=${r.evidence || ''} lesson=${r.lesson || ''}`),
        });
      } catch {}
    }
  } catch {}
  // BM25 index.
  const df = new Map();
  let total = 0;
  for (const c of chunks) {
    if (!c.tf) {
      c.tokens = tokenize(c.text + ' ' + c.title);
      c.dl = c.tokens.length;
      c.tf = new Map();
      for (const t of c.tokens) c.tf.set(t, (c.tf.get(t) || 0) + 1);
      c.uniq = [...c.tf.keys()];
    }
    total += c.dl;
    for (const t of c.uniq) df.set(t, (df.get(t) || 0) + 1);
  }
  for (const p of fileChunks.keys()) if (!seen.has(p)) fileChunks.delete(p);
  return { chunks, df, avgdl: chunks.length ? total / chunks.length : 0, files: files.length };
}

function corpusSig() {
  const paths = new Set();
  for (const dir of [join(VAULT, 'Nova'), join(VAULT, 'Powers'), join(VAULT, 'repos'), join(HOME, 'skills'), join(STORE, 'memory', 'notes')]) {
    for (const p of walkMd(dir)) paths.add(p);
  }
  for (const p of walkMd(VAULT, { recursive: false })) paths.add(p);
  for (const p of [join(CLI_DIR, 'SOUL.md'), join(STORE, 'memory', 'facts.json'), EXPERIENCE_FILE]) paths.add(p);
  const hash = createHash('sha256');
  for (const p of [...paths].sort()) hash.update(fileStamp(p)).update('\n');
  return hash.digest('hex');
}

let CACHE = null;
function ensureCorpus() {
  const sig = corpusSig();
  if (!CACHE || CACHE.sig !== sig) CACHE = { sig, ...buildCorpus() };
  return CACHE;
}

function bm25Rank(query, corpus, topN) {
  const q = [...new Set(tokenize(query))];
  const { chunks, df, avgdl } = corpus;
  const N = chunks.length;
  if (!N || !q.length) return [];
  const k1 = 1.5, b = 0.75;
  const scored = [];
  for (let i = 0; i < N; i++) {
    const c = chunks[i];
    let score = 0;
    for (const t of q) {
      // Precomputed term-frequency map: O(query terms) per chunk instead of
      // scanning the whole token array for every query term.
      const freq = c.tf ? (c.tf.get(t) || 0) : (c.tokens ? c.tokens.filter((x) => x === t).length : 0);
      if (!freq) continue;
      const idf = Math.log(1 + (N - (df.get(t) || 0) + 0.5) / ((df.get(t) || 0) + 0.5));
      const denom = freq + k1 * (1 - b + b * (avgdl ? c.dl / avgdl : 1));
      score += idf * (freq * (k1 + 1)) / denom;
    }
    if (score > 0) scored.push({ i, score });
  }
  scored.sort((a, z) => z.score - a.score);
  return scored.slice(0, topN);
}

function snippetFor(text, query) {
  const flat = String(text || '').replace(/\s+/g, ' ').trim();
  const terms = tokenize(query);
  const low = flat.toLowerCase();
  let at = -1;
  for (const t of terms) { const i = low.indexOf(t); if (i >= 0 && (at === -1 || i < at)) at = i; }
  if (at === -1) return redact(flat.slice(0, 300));
  const a = Math.max(0, at - 110), z = Math.min(flat.length, at + 220);
  return redact((a > 0 ? '…' : '') + flat.slice(a, z) + (z < flat.length ? '…' : ''));
}

/** Append a verified/unverified experience record (Execute→Verify→Learn). */
export function logExperience(rec = {}) {
  const row = {
    ts: new Date().toISOString(),
    source: String(rec.source || 'pc'),
    task: redact(rec.task).slice(0, 300),
    outcome: ['verified', 'failed', 'blocked', 'unverified'].includes(rec.outcome) ? rec.outcome : 'unverified',
    method: redact(rec.method).slice(0, 200),
    evidence: redact(rec.evidence).slice(0, 600),
    lesson: redact(rec.lesson).slice(0, 400),
  };
  let result;
  try {
    // Cross-process lock: the dedupe scan, append and cap-trim are one
    // read-modify-write cycle, so concurrent writers never lose rows or
    // double-append the same record.
    result = withStoreLock('experience', () => {
      mkdirSync(dirname(EXPERIENCE_FILE), { recursive: true });
      let lines = [];
      try { lines = readFileSync(EXPERIENCE_FILE, 'utf8').split('\n').filter(Boolean); } catch {}
      const fingerprint = JSON.stringify({ ...row, ts: '' });
      let duplicate = false;
      for (let i = lines.length - 1, seen = 0; i >= 0 && seen < EXPERIENCE_DEDUPE_WINDOW; i--, seen++) {
        try {
          const prev = JSON.parse(lines[i]);
          if (JSON.stringify({ ...prev, ts: '' }) === fingerprint) { duplicate = true; break; }
        } catch {}
      }
      if (duplicate) return { ok: true, duplicate: true, output: `Experience already logged (${row.outcome}).` };
      if (lines.length + 1 > EXPERIENCE_MAX_ROWS) {
        // Over the cap: trim to the newest rows and rewrite atomically (unique tmp name).
        lines.push(JSON.stringify(row));
        const kept = lines.slice(lines.length - EXPERIENCE_KEEP_ROWS);
        const tmp = EXPERIENCE_FILE + '.' + process.pid + '.' + Date.now() + '.tmp';
        writeFileSync(tmp, kept.join('\n') + '\n', 'utf8');
        renameSync(tmp, EXPERIENCE_FILE);
      } else {
        // Fast path: O_APPEND of one small line — no full rewrite.
        appendFileSync(EXPERIENCE_FILE, JSON.stringify(row) + '\n', 'utf8');
      }
      return { ok: true, output: `Experience logged (${row.outcome}).` };
    });
  } catch (e) { return { ok: false, error: String(e?.message || e).slice(0, 200) }; }
  CACHE = null; // experience is corpus — next search rebuilds
  return result;
}

/** Hybrid search: BM25 exact + SisterMind fuzzy recall, RRF-fused. */
export function searchHybrid(query, { limit = 8 } = {}) {
  const q = String(query || '').trim();
  if (!q) return { ok: false, error: 'search needs a query.', hits: [] };
  const corpus = ensureCorpus();
  const fused = new Map();
  const addHit = (key, hit, rank, weight) => {
    const cur = fused.get(key);
    const score = weight / (60 + rank + 1);
    if (cur) cur.score += score;
    else fused.set(key, { ...hit, score });
  };
  bm25Rank(q, corpus, 30).forEach((r, rank) => {
    const c = corpus.chunks[r.i];
    addHit(`${c.source}::${c.title}`, { source: c.source, title: c.title, snippet: snippetFor(c.text, q) }, rank, 1.0);
  });
  try {
    const rec = SisterMind.search(q, { limit: 20 });
    if (rec && rec.ok) {
      (rec.hits || []).forEach((h, rank) => {
        const title = h.kind === 'fact' ? h.key : (h.title || h.id || h.kind);
        const snippet = h.kind === 'fact'
          ? String(typeof h.value === 'string' ? h.value : JSON.stringify(h.value || '')).slice(0, 300)
          : h.kind === 'session' ? `session ${h.startedISO || ''} · ${((h.topics || []).join(', '))}`
          : `${h.url || ''} ${h.id || ''}`.trim();
        addHit(`recall:${h.kind}::${title}`, { source: `memory·${h.kind}`, title: String(title), snippet: redact(snippet) }, rank, 0.8);
      });
    }
  } catch {}
  const hits = [...fused.values()]
    .sort((a, z) => z.score - a.score)
    .slice(0, Math.max(1, Number(limit) || 8))
    .map((h) => ({ source: h.source, title: h.title, snippet: h.snippet, score: Number(h.score.toFixed(4)) }));
  return { ok: true, count: hits.length, hits };
}

export function hybridText(query, opts = {}) {
  const r = searchHybrid(query, opts);
  if (!r.ok) return r;
  if (!r.hits.length) return { ok: true, output: `No matching knowledge for "${query}".` };
  return { ok: true, output: r.hits.map((h) => `- [${h.source}] ${h.title}: ${h.snippet}`).join('\n') };
}

export function ragStats() {
  const c = ensureCorpus();
  return { chunks: c.chunks.length, files: c.files };
}
