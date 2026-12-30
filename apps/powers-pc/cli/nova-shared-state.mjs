import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';

const STATE_DIR = path.join(os.homedir(), '.nova-cli', 'shared-sessions');

function sessionPath(sessionId) {
  const safe = String(sessionId || 'default').replace(/[^a-zA-Z0-9._-]/g, '_');
  return path.join(STATE_DIR, `${safe}.json`);
}

export function listSharedSessions() {
  if (!fs.existsSync(STATE_DIR)) return [];
  return fs.readdirSync(STATE_DIR).filter(f => f.endsWith('.json')).map(f => f.replace(/\.json$/, ''));
}

export function getSharedState(sessionId = 'default', key = null) {
  const p = sessionPath(sessionId);
  if (!fs.existsSync(p)) return { ok: true, sessionId, state: {}, updatedAt: null };
  const data = JSON.parse(fs.readFileSync(p, 'utf8'));
  if (key) return { ok: true, sessionId, key, value: data.state?.[key] ?? null, updatedAt: data.updatedAt || null };
  return { ok: true, sessionId, state: data.state || {}, updatedAt: data.updatedAt || null };
}

export function setSharedState(sessionId = 'default', key, value) {
  if (!key) return { ok: false, error: 'key required' };
  fs.mkdirSync(STATE_DIR, { recursive: true });
  const p = sessionPath(sessionId);
  const lock = p + '.lock';
  const deadline = Date.now() + 3000;
  const delay = new Int32Array(new SharedArrayBuffer(4));
  for (;;) {
    try { fs.mkdirSync(lock, { mode: 0o700 }); break; }
    catch (error) {
      if (error.code !== 'EEXIST') throw error;
      if (Date.now() >= deadline) return { ok: false, error: 'Shared session locked: ' + lock };
      Atomics.wait(delay, 0, 0, 10);
    }
  }
  const tmp = path.join(lock, 'state');
  try {
    const current = fs.existsSync(p) ? JSON.parse(fs.readFileSync(p, 'utf8')) : {};
    current.state = { ...current.state, [String(key)]: value };
    current.updatedAt = new Date().toISOString();
    fs.writeFileSync(tmp, JSON.stringify(current, null, 2), { flag: 'wx', mode: 0o600 });
    fs.renameSync(tmp, p);
    return { ok: true, sessionId, key: String(key), value, updatedAt: current.updatedAt };
  } finally {
    fs.rmSync(tmp, { force: true });
    fs.rmdirSync(lock);
  }
}
