// Learn-everything sync (owner order 2026-12-14: "how she learn
// everything thats whats needed"). One pass collects session
// *metadata* (ids, titles, times, statuses — never bodies, never
// secrets) from every agent on this Mac — Powers jobs/sessions,
// OpenCode (sqlite session_v2), Hermes (sessions list), Antigravity
// (conversations list) — and files the new ones into the shared
// learning stores so BOTH brains can get to them the same way:
//   experience.jsonl (Powers RAG + recall)
//   daily Obsidian note in NovaVault/Powers (human record, RAG-indexed)
//   shared-memory fact (syncs to Nova phone brain via syncToPhone)
// Phone Cabinet (212) renders facts+experience from that brain file.
// Deduped by a state file; first run seeds older items silently and
// only the newest 30 per source become experience entries.
import { spawnSync } from 'node:child_process';
import { existsSync, readFileSync, writeFileSync, readdirSync, statSync, mkdirSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { homedir } from 'node:os';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { SisterMind } from '../nova-mind.mjs';
import { logExperience } from '../nova-rag.mjs';
import { SisterTools } from '../nova-tools.mjs';

const HOME = homedir();
const STORE = join(HOME, '.nova-cli');
const VAULT = join(HOME, 'NovaVault');
const STATE_FILE = join(STORE, 'learn-sync-state.json');
const PER_SOURCE_CANDIDATES = 30;

function redact(text, max = 100) {
  let t = String(text || '').replace(/\s+/g, ' ').trim();
  try { t = SisterTools._redact(t); } catch {}
  t = t.replace(/sk-or-v1-[0-9a-f]{8,}/gi, '[redacted]').replace(/sk_[A-Za-z0-9]{8,}/g, '[redacted]').replace(/ghp_[A-Za-z0-9]{8,}/g, '[redacted]');
  return t.slice(0, max);
}

function runBin(bin, args, timeoutMs = 60000) {
  const r = spawnSync(bin, args, {
    cwd: HOME,
    env: { ...process.env, PATH: `${join(HOME, '.local', 'bin')}:${join(HOME, '.opencode', 'bin')}:${process.env.PATH || ''}` },
    input: '', encoding: 'utf8', timeout: timeoutMs, maxBuffer: 8 * 1024 * 1024,
  });
  return { rc: r.status ?? -1, stdout: String(r.stdout || ''), stderr: String(r.stderr || '') };
}

function isoFromMs(ms) {
  const n = Number(ms);
  return Number.isFinite(n) && n > 0 ? new Date(n).toISOString() : '';
}

function collectPowers() {
  const out = [];
  const jobsDir = join(STORE, 'jobs');
  try {
    const files = readdirSync(jobsDir).filter((f) => f.endsWith('.json'))
      .map((f) => join(jobsDir, f))
      .sort((a, b) => statSync(b).mtimeMs - statSync(a).mtimeMs).slice(0, 60);
    for (const p of files) {
      try {
        const j = JSON.parse(readFileSync(p, 'utf8'));
        out.push({
          source: 'powers', id: String(j.id || p.split('/').pop()),
          title: redact(j.input || j.prompt || j.title || '', 100),
          updatedISO: j.updatedAt || j.startedAt || new Date(statSync(p).mtimeMs).toISOString(),
          status: String(j.status || ''),
        });
      } catch {}
    }
  } catch {}
  try {
    const memDir = join(STORE, 'memory');
    for (const f of readdirSync(memDir).filter((x) => x.startsWith('session-') && x.endsWith('.json')).slice(0, 60)) {
      const p = join(memDir, f);
      let title = f, updated = new Date(statSync(p).mtimeMs).toISOString();
      try {
        const j = JSON.parse(readFileSync(p, 'utf8'));
        title = redact(j.title || j.label || f, 100);
        updated = j.updatedISO || j.startedISO || updated;
      } catch {}
      out.push({ source: 'powers-session', id: f.replace(/\.json$/, ''), title, updatedISO: updated, status: '' });
    }
  } catch {}
  return out;
}

const OC_PY = "import sqlite3,json,os; con=sqlite3.connect('file:'+os.path.expanduser('~/.local/share/opencode/opencode.db')+'?mode=ro',uri=True,timeout=10); rows=con.execute('select id,title,time_updated from session_v2 order by time_updated desc limit 60').fetchall(); print(json.dumps([{'id':r[0],'title':r[1],'updatedMs':r[2]} for r in rows]))";

function collectOpenCode() {
  const out = [];
  try {
    const r = spawnSync('/usr/bin/python3', ['-c', OC_PY], { encoding: 'utf8', timeout: 60000, maxBuffer: 8 * 1024 * 1024 });
    const arr = JSON.parse(String(r.stdout || '[]'));
    for (const s of arr) {
      out.push({ source: 'opencode', id: String(s.id), title: redact(s.title || '', 100), updatedISO: isoFromMs(s.updatedMs), status: '' });
    }
  } catch {}
  return out;
}

function hermesBin() {
  const inst = join(HOME, '.local', 'bin', 'hermes');
  if (existsSync(inst)) return inst;
  const dev = join(HOME, 'hermes-agent', '.venv', 'bin', 'hermes');
  return existsSync(dev) ? dev : 'hermes';
}

function collectHermes() {
  const out = [];
  try {
    const r = runBin(hermesBin(), ['sessions', 'list'], 60000);
    for (const line of (r.stdout || '').split('\n')) {
      const t = line.trim();
      if (!t || /^no sessions/i.test(t)) continue;
      const id = (t.split(/\s+/)[0] || '').slice(0, 80);
      out.push({ source: 'hermes', id: id || `line-${out.length}`, title: redact(t, 100), updatedISO: '', status: '' });
    }
  } catch {}
  return out;
}

function collectAntigravity() {
  const out = [];
  const agy = join(HOME, '.local', 'bin', 'agy');
  try {
    const r = runBin(existsSync(agy) ? agy : 'agy', ['conversations', 'list'], 60000);
    for (const line of (r.stdout || '').split('\n')) {
      const m = line.match(/^([0-9a-f]{8}-[0-9a-f-]{27,})\s+\S+\s+(.+?)\s{2,}(\S+)?\s*(.*)$/);
      if (!m) continue;
      out.push({ source: 'antigravity', id: m[1], title: redact(m[4] || '', 100), updatedISO: '', status: m[3] || '' });
    }
  } catch {}
  return out;
}

function loadState() {
  try {
    const d = JSON.parse(readFileSync(STATE_FILE, 'utf8'));
    return (d && typeof d === 'object' && d.seen && typeof d.seen === 'object') ? d : { seen: {} };
  } catch { return { seen: {} }; }
}

export async function learnSync({ dryRun = false } = {}) {
  const groups = {
    powers: collectPowers(),
    opencode: collectOpenCode(),
    hermes: collectHermes(),
    antigravity: collectAntigravity(),
  };
  const state = loadState();
  const counts = {};
  const fresh = [];
  let seeded = 0;
  for (const [source, items] of Object.entries(groups)) {
    counts[source] = items.length;
    const sorted = [...items].sort((a, b) => String(b.updatedISO || '').localeCompare(String(a.updatedISO || '')));
    const candidates = sorted.slice(0, PER_SOURCE_CANDIDATES);
    for (const it of sorted.slice(PER_SOURCE_CANDIDATES)) {
      const key = `${source}:${it.id}`;
      if (state.seen[key] !== it.updatedISO) { state.seen[key] = it.updatedISO; seeded++; }
    }
    for (const it of candidates) {
      const key = `${source}:${it.id}`;
      if (state.seen[key] !== it.updatedISO) {
        fresh.push(it);
        state.seen[key] = it.updatedISO;
      }
    }
  }
  fresh.sort((a, b) => String(b.updatedISO || '').localeCompare(String(a.updatedISO || '')));

  const day = new Date().toISOString().slice(0, 10);
  const notePath = join(VAULT, 'Powers', `${day} Learning Sync.md`);
  let learned = 0;
  if (!dryRun) {
    for (const it of fresh.slice(0, 60)) {
      const st = String(it.status || '').toLowerCase();
      const outcome = it.source === 'powers' && ['done', 'completed', 'success'].includes(st) ? 'verified'
        : it.source === 'powers' && ['failed', 'error'].includes(st) ? 'failed' : 'unverified';
      const r = logExperience({
        source: 'pc',
        task: `${it.source}: ${it.title || it.id}`,
        outcome,
        method: `learn-sync metadata from ${it.source}`,
        evidence: `id ${it.id} updated ${it.updatedISO || 'unknown'}`,
        lesson: '',
      });
      if (r.ok) learned++;
    }
    mkdirSync(dirname(notePath), { recursive: true });
    const rows = fresh.slice(0, 40).map((it) => `- [${it.source}] ${it.updatedISO || '—'} · ${it.id.slice(0, 40)} · ${it.title || '(no title)'}`);
    const body = [
      `# ${day} Learning Sync`,
      '',
      `Generated ${new Date().toISOString()} by nova-learn-sync (metadata only — no bodies, no secrets).`,
      `Counts: ${Object.entries(counts).map(([k, v]) => `${k}=${v}`).join(' · ')} · newly learned: ${learned} · seeded silently: ${seeded}`,
      '',
      '## Newest learned items',
      ...(rows.length ? rows : ['- (nothing new)']),
      '',
      'Stored also in: shared memory fact `learn_sync_' + day.replaceAll('-', '_') + '`, experience.jsonl, and phone brain sync (facts + experience tail).',
      '',
    ].join('\n');
    writeFileSync(notePath, body, 'utf8');
    writeFileSync(STATE_FILE, JSON.stringify(state, null, 2) + '\n', { mode: 0o600 });
    SisterMind.remember(`learn_sync_${day.replaceAll('-', '_')}`,
      `LEARN SYNC ${day}: Powers ${counts.powers || 0}, OpenCode ${counts.opencode || 0}, Hermes ${counts.hermes || 0}, Antigravity ${counts.antigravity || 0} sessions indexed; ${learned} newly learned into experience + Obsidian note Powers/${day} Learning Sync.md. One shelf: learned -> shared memory + experience; human notes -> Obsidian; RAG finds both; phone Cabinet mirrors both.`,
      { tags: ['learning', 'sync'], source: 'pc' });
    try { await SisterMind.syncToPhone(); } catch {}
  }
  return { ok: true, dryRun, counts, newlyLearned: dryRun ? fresh.length : learned, freshCandidates: fresh.length, seeded, notePath: dryRun ? notePath : notePath };
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const dryRun = process.argv.includes('--dry-run');
  const r = await learnSync({ dryRun });
  console.log(JSON.stringify(r).slice(0, 1200));
  process.exit(0);
}
