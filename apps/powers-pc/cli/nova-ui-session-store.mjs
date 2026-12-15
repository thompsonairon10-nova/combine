import { existsSync, mkdirSync, readFileSync, renameSync, unlinkSync, writeFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { join } from 'node:path';

const directory = process.env.NOVA_UI_HISTORY_HOME || join(homedir(), '.nova-cli', 'ui-sessions');
const safeId = value => /^[a-f0-9-]{20,64}$/i.test(String(value || '')) ? String(value) : '';

function cleanMessages(messages, redact = value => String(value)) {
  if (!Array.isArray(messages)) return [];
  return messages.filter(m => ['user', 'assistant'].includes(m?.role) && typeof m.content === 'string')
    .filter(m => !(m.role === 'user' && /^TOOL_RESULT\s*\(/i.test(m.content)))
    .filter(m => !(m.role === 'assistant' && /```(?:action|json)\s*[\s\S]*?"tool"\s*:/i.test(m.content)))
    .map(m => ({ role: m.role, content: redact(m.content.replace(/```(?:action|json)[\s\S]*?```/gi, '[tool action omitted]')).slice(0, 12000) }))
    .filter(m => m.content.trim()).slice(-80);
}

function readIndex() {
  try {
    const value = JSON.parse(readFileSync(join(directory, 'index.json'), 'utf8'));
    return Array.isArray(value) ? value.filter(x => x && safeId(x.id)).slice(-30) : [];
  } catch { return []; }
}

function writeAtomic(path, content) {
  const temp = `${path}.${process.pid}.tmp`;
  writeFileSync(temp, content, { encoding: 'utf8', mode: 0o600 });
  renameSync(temp, path);
}

export const NovaUiSessions = {
  save(id, messages, redact, run = null) {
    const key = safeId(id);
    if (!key) return { ok: false, error: 'Invalid chat session id.' };
    try {
      mkdirSync(directory, { recursive: true });
      const transcript = cleanMessages(messages, redact);
      const path = join(directory, `${key}.json`);
      let previous = {}; try { previous = JSON.parse(readFileSync(path, 'utf8')); } catch {}
      const runs = Array.isArray(previous.runs) ? previous.runs : [];
      if (run && run.id) runs.push({ id:String(run.id), at:String(run.at || new Date().toISOString()), status:String(run.status || 'done'), events:Array.isArray(run.events) ? run.events.slice(-120) : [] });
      writeAtomic(path, JSON.stringify({ id: key, updatedAt: new Date().toISOString(), messages: transcript, runs:runs.slice(-20) }));
      const index = readIndex().filter(item => item.id !== key);
      index.push({ id: key, updatedAt: new Date().toISOString() });
      const keep = index.slice(-30);
      writeAtomic(join(directory, 'index.json'), JSON.stringify(keep));
      for (const item of index.slice(0, -30)) {
        const old = join(directory, `${item.id}.json`);
        try { if (existsSync(old)) unlinkSync(old); } catch {}
      }
      return { ok: true, count: transcript.length };
    } catch (error) { return { ok: false, error: error?.message || String(error) }; }
  },
  get(id) {
    const key = safeId(id); if (!key) return null;
    try { const item = JSON.parse(readFileSync(join(directory, `${key}.json`), 'utf8')); return { id: key, messages: cleanMessages(item.messages), runs:Array.isArray(item.runs)?item.runs.slice(-20):[] }; } catch { return null; }
  },
  latest() {
    const index = readIndex();
    for (const item of index.reverse()) { const session = this.get(item.id); if (session) return session; }
    return null;
  },
  list() { return readIndex().slice().reverse().map(({ id, updatedAt }) => ({ id, updatedAt })); },
};

