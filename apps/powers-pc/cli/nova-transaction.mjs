/**
 * Transaction engine (Phase 5): pre-change snapshots with hash manifests,
 * verified restore/rollback, and post-change audits (changed files +
 * syntax checks). Snapshots live outside git under ~/.nova-cli/transactions.
 */
import { existsSync, mkdirSync, readFileSync, writeFileSync, copyFileSync, readdirSync, statSync, unlinkSync, renameSync, lstatSync } from 'node:fs';
import { join, resolve, basename } from 'node:path';
import { homedir } from 'node:os';
import { createHash, randomBytes } from 'node:crypto';
import { spawnSync } from 'node:child_process';

const STORE = process.env.NOVA_LINK_HOME || join(homedir(), '.nova-cli');
const TX_DIR = join(STORE, 'transactions');

function sha256(file) {
  return createHash('sha256').update(readFileSync(file)).digest('hex');
}

function safeTxId(id) {
  const s = String(id || '').trim();
  return /^[a-z0-9][a-z0-9_-]{0,79}$/i.test(s) ? s : null;
}

function collectFiles(inputs, limit = 500) {
  const out = [];
  const walk = (p) => {
    if (out.length >= limit) return;
    let st;
    try { st = statSync(p); } catch { return; }
    if (st.isFile()) { out.push(p); return; }
    if (!st.isDirectory()) return;
    let names = [];
    try { names = readdirSync(p).sort(); } catch { return; }
    for (const n of names) {
      if (n === '.git' || n === 'node_modules' || n === '__pycache__') continue;
      walk(join(p, n));
      if (out.length >= limit) return;
    }
  };
  for (const input of inputs) walk(resolve(String(input)));
  return [...new Set(out)];
}

function readManifest(id) {
  const dir = join(TX_DIR, id);
  try { return JSON.parse(readFileSync(join(dir, 'manifest.json'), 'utf8')); } catch { return null; }
}

export function snapshotFiles(paths = [], { label = '' } = {}) {
  try {
    const files = collectFiles(Array.isArray(paths) ? paths : [paths]);
    if (!files.length) return { ok: false, error: 'snapshot_files needs at least one existing file/path.' };
    const id = `tx-${Date.now().toString(36)}-${randomBytes(3).toString('hex')}`;
    const dir = join(TX_DIR, id);
    const stash = join(dir, 'files');
    mkdirSync(stash, { recursive: true });
    const entries = [];
    files.forEach((src, i) => {
      const stored = `${i}-${basename(src)}`;
      copyFileSync(src, join(stash, stored));
      const st = statSync(src);
      entries.push({ src, stored, bytes: st.size, sha256: sha256(src) });
    });
    const manifest = { id, label: String(label || '').slice(0, 200), createdAt: new Date().toISOString(), entries };
    writeFileSync(join(dir, 'manifest.json'), JSON.stringify(manifest, null, 2) + '\n', 'utf8');
    return { ok: true, id, dir, count: entries.length, output: `Snapshot ${id}: ${entries.length} file(s) -> ${dir}` };
  } catch (e) {
    return { ok: false, error: e?.message || String(e) };
  }
}

export function listTransactions(limit = 20) {
  try {
    if (!existsSync(TX_DIR)) return { ok: true, count: 0, transactions: [] };
    const max = Math.max(1, Math.min(200, Number(limit) || 20));
    const items = readdirSync(TX_DIR)
      .map(name => readManifest(name))
      .filter(Boolean)
      .sort((a, b) => String(b.createdAt || '').localeCompare(String(a.createdAt || '')))
      .slice(0, max)
      .map(m => ({ id: m.id, label: m.label || '', createdAt: m.createdAt, count: m.entries?.length || 0 }));
    return { ok: true, count: items.length, transactions: items };
  } catch (e) {
    return { ok: false, error: e?.message || String(e), transactions: [] };
  }
}

export function restoreTransaction(id, { copy = copyFileSync, install = renameSync } = {}) {
  try {
    const safe = safeTxId(id);
    if (!safe) return { ok: false, error: 'restore needs a valid transaction id.' };
    const manifest = readManifest(safe);
    if (!manifest) return { ok: false, error: `Unknown transaction "${safe}".` };
    const dir = join(TX_DIR, safe);
    // Verify every stashed copy before touching any live file.
    for (const entry of manifest.entries || []) {
      const stashed = join(dir, 'files', entry.stored);
      if (!existsSync(stashed)) return { ok: false, error: `Snapshot file missing: ${entry.stored}` };
      if (sha256(stashed) !== entry.sha256) return { ok: false, error: `Snapshot hash mismatch: ${entry.stored} (refusing partial restore)` };
    }
    // Stage originals first, then replace through same-directory temp files.
    // On any failure, restore every original from the staged copies. If recovery
    // itself fails, keep its backup and return the exact recoverable paths.
    const staged = [];
    const token = randomBytes(4).toString('hex');
    try {
      for (const [i, entry] of (manifest.entries || []).entries()) {
        mkdirSync(join(entry.src, '..'), { recursive: true });
        const backup = `${entry.src}.nova-restore-${token}.bak`;
        const replacement = `${entry.src}.nova-restore-${token}.tmp`;
        const current = lstatSync(entry.src, {throwIfNoEntry:false});
        if (current && !current.isFile()) throw Error('Expected a regular file: '+entry.src);
        const existed = Boolean(current);
        const original = existed ? sha256(entry.src) : null;
        const item = { src: entry.src, backup, replacement, existed, original, expected:entry.sha256, attempted: false };
        staged.push(item);
        if (existed) {
          copy(entry.src,backup);
          if (sha256(backup)!==original) throw Error('Backup verification failed: '+entry.src);
        }
        copy(join(dir, 'files', entry.stored), replacement);
      }
      for (const item of staged) {
        if (sha256(item.replacement)!==item.expected) throw Error('Invalid staged file: '+item.src);
        if (item.existed ? sha256(item.src)!==item.original : lstatSync(item.src,{throwIfNoEntry:false}))
          throw Error('File changed during restore: '+item.src);
        item.identity = lstatSync(item.replacement);
        install(item.replacement, item.src);
        item.attempted = true;
        item.verified = sha256(item.src)===item.expected;
        if (!item.verified) throw Error('Restore verification failed: '+item.src);
      }
    } catch (error) {
      const recoveryErrors = [];
      for (const item of staged.reverse()) {
        if (!item.attempted) continue;
        try {
          const current = lstatSync(item.src,{throwIfNoEntry:false});
          if (!current || current.dev!==item.identity.dev || current.ino!==item.identity.ino ||
              (item.verified && sha256(item.src)!==item.expected)) {
            throw Error('Concurrent edit preserved; manual recovery required');
          }
          if (item.existed) {
            renameSync(item.backup,item.src);
            if (sha256(item.src)!==item.original) throw Error('Rollback verification failed');
          }
          else if (existsSync(item.src)) unlinkSync(item.src);
        } catch (e) { recoveryErrors.push(`${item.src}: ${e?.message || e}`); }
      }
      for (const item of staged) {
        try { if (existsSync(item.replacement)) unlinkSync(item.replacement); } catch {}
        if (!recoveryErrors.length) { try { unlinkSync(item.backup); } catch {} }
      }
      if (recoveryErrors.length) return { ok: false, recoverable: true, error: error?.message || String(error), recoveryErrors, backups: staged.filter(x => x.existed && existsSync(x.backup)).map(x => x.backup) };
      return { ok: false, recoverable: false, error: error?.message || String(error), output: 'Restore failed; original files were recovered.' };
    }
    for (const item of staged) { try { if (item.existed) unlinkSync(item.backup); unlinkSync(item.replacement); } catch {} }
    return { ok: true, id: safe, count: manifest.entries?.length || 0, output: `Restored ${manifest.entries?.length || 0} file(s) from ${safe}.` };
  } catch (e) {
    return { ok: false, error: e?.message || String(e) };
  }
}

function syntaxCheck(file) {
  const ext = file.split('.').pop().toLowerCase();
  try {
    if (['mjs', 'js', 'cjs'].includes(ext)) {
      const r = spawnSync(process.execPath, ['--check', file], { encoding: 'utf8', timeout: 30000 });
      return { file, ok: r.status === 0, error: r.status === 0 ? '' : String(r.stderr || r.stdout || 'syntax check failed').slice(0, 400) };
    }
    if (ext === 'py') {
      const r = spawnSync('python3', ['-c', 'import sys; compile(open(sys.argv[1], encoding="utf-8").read(), sys.argv[1], "exec")', file], { encoding: 'utf8', timeout: 30000 });
      return { file, ok: r.status === 0, error: r.status === 0 ? '' : String(r.stderr || r.stdout || 'python compile failed').slice(0, 400) };
    }
    if (ext === 'sh') {
      const r = spawnSync('bash', ['-n', file], { encoding: 'utf8', timeout: 30000 });
      return { file, ok: r.status === 0, error: r.status === 0 ? '' : String(r.stderr || r.stdout || 'bash syntax failed').slice(0, 400) };
    }
  } catch (e) {
    return { file, ok: false, error: e?.message || String(e) };
  }
  return null;
}

/** Post-change audit: git changed files + syntax checks on changed source. */
export function auditChangeSet(cwd = '.') {
  try {
    const dir = resolve(String(cwd || '.'));
    const git = spawnSync('git', ['-C', dir, 'status', '--porcelain'], { encoding: 'utf8', timeout: 30000 });
    if (git.status !== 0) {
      return { ok: false, error: `audit needs a git repo at ${dir}: ${String(git.stderr || '').trim().slice(0, 300)}`, changed: [], checks: [] };
    }
    const changed = String(git.stdout || '').split('\n').filter(Boolean).map(line => {
      const p = line.slice(3).trim();
      return p.includes(' -> ') ? p.split(' -> ').pop().trim() : p.replace(/^"|"$/g, '');
    }).filter(Boolean);
    const checks = [];
    for (const rel of changed) {
      const full = join(dir, rel);
      if (!existsSync(full)) continue;
      const c = syntaxCheck(full);
      if (c) checks.push({ ...c, file: rel });
    }
    const failed = checks.filter(c => !c.ok);
    return {
      ok: failed.length === 0,
      cwd: dir,
      changed,
      dirtyCount: changed.length,
      checks,
      securityNote: changed.some(f => /(?:^|\/)\.env(?:\.|$)|nova-release\.|keystore|\.jks$|\.p12$/.test(f)) ? 'WARNING: secret/signing paths appear in the changed set — never commit those.' : '',
      output: `Changed ${changed.length} file(s); syntax checks ${checks.length - failed.length}/${checks.length} passed.`,
    };
  } catch (e) {
    return { ok: false, error: e?.message || String(e), changed: [], checks: [] };
  }
}

export const NovaTransaction = {
  snapshotFiles, listTransactions, restoreTransaction, auditChangeSet,
  paths: { TX_DIR },
};
